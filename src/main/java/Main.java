import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Scanner;
import java.util.Set;

public class Main {
    public static void main(String[] args) throws Exception {

        Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd");

        // Test if the terminal actually accepts the raw mode command by explicitly targeting /dev/tty
        boolean isInteractive = enableRawMode();
        if (isInteractive) {
            disableRawMode(); // Reset it until we enter the loop
        }
        
        Scanner scanner = isInteractive ? null : new Scanner(System.in);

        while (true) {
            System.out.print("$ ");
            System.out.flush(); 
            
            String input;
            
            if (isInteractive) {
                // We have a real terminal that accepts raw mode, handle autocomplete
                enableRawMode();
                try {
                    input = readLineWithAutocomplete(builtins);
                } finally {
                    // Always restore the terminal before executing commands
                    disableRawMode();
                }
            } else {
                // Input is piped or stty failed. Read the line normally using Scanner.
                input = scanner.hasNextLine() ? scanner.nextLine() : null;
            }

            if (input == null) {
                break; // EOF
            }

            // 1. Parse the input string into a pipeline of arguments, respecting quotes and escapes
            List<List<String>> pipelineArgs = parsePipeline(input);
            if (pipelineArgs.isEmpty() || pipelineArgs.get(0).isEmpty()) {
                continue;
            }

            if (pipelineArgs.size() == 1) {
                // --- SINGLE COMMAND EXECUTION ---
                List<String> parsedArgs = pipelineArgs.get(0);
                String command = parsedArgs.get(0);

                // Extract redirection operators if they exist (looping backwards to safely remove elements)
                String stdoutFile = null;
                String stderrFile = null;
                boolean appendStdout = false;
                boolean appendStderr = false;
                
                for (int i = parsedArgs.size() - 2; i >= 0; i--) {
                    String arg = parsedArgs.get(i);
                    if (arg.equals(">") || arg.equals("1>")) {
                        stdoutFile = parsedArgs.get(i + 1);
                        appendStdout = false;
                        parsedArgs.remove(i + 1);
                        parsedArgs.remove(i);
                    } else if (arg.equals(">>") || arg.equals("1>>")) {
                        stdoutFile = parsedArgs.get(i + 1);
                        appendStdout = true;
                        parsedArgs.remove(i + 1);
                        parsedArgs.remove(i);
                    } else if (arg.equals("2>")) {
                        stderrFile = parsedArgs.get(i + 1);
                        appendStderr = false;
                        parsedArgs.remove(i + 1);
                        parsedArgs.remove(i);
                    } else if (arg.equals("2>>")) {
                        stderrFile = parsedArgs.get(i + 1);
                        appendStderr = true;
                        parsedArgs.remove(i + 1);
                        parsedArgs.remove(i);
                    }
                }

                // Determine output and error streams for built-in commands
                PrintStream out = System.out;
                PrintStream err = System.err;
                
                if (stdoutFile != null) {
                    File f = new File(stdoutFile);
                    if (f.getParentFile() != null) f.getParentFile().mkdirs();
                    out = new PrintStream(new FileOutputStream(f, appendStdout));
                }
                if (stderrFile != null) {
                    File f = new File(stderrFile);
                    if (f.getParentFile() != null) f.getParentFile().mkdirs();
                    err = new PrintStream(new FileOutputStream(f, appendStderr));
                }

                try {
                    // Handle exit command
                    if (command.equals("exit")) {
                        break;
                    } 
                    // Handle echo command
                    else if (command.equals("echo")) {
                        out.println(String.join(" ", parsedArgs.subList(1, parsedArgs.size())));
                    } 
                    // Handle pwd command
                    else if (command.equals("pwd")) {
                        out.println(System.getProperty("user.dir"));
                    }
                    // Handle cd command
                    else if (command.equals("cd")) {
                        if (parsedArgs.size() > 1) {
                            String pathArg = parsedArgs.get(1);
                            String originalPathArg = pathArg; 
                            
                            // Handle tilde (~) expansion
                            if (pathArg.startsWith("~")) {
                                String homePath = System.getenv("HOME");
                                if (homePath != null) {
                                    pathArg = homePath + pathArg.substring(1);
                                }
                            }
                            
                            Path currentPath = Paths.get(System.getProperty("user.dir"));
                            Path resolvedPath = currentPath.resolve(pathArg).normalize();

                            if (Files.exists(resolvedPath) && Files.isDirectory(resolvedPath)) {
                                System.setProperty("user.dir", resolvedPath.toString());
                            } else {
                                System.out.println("cd: " + originalPathArg + ": No such file or directory");
                            }
                        }
                    }
                    // Handle type command
                    else if (command.equals("type")) {
                        if (parsedArgs.size() > 1) {
                            String target = parsedArgs.get(1);

                            if (builtins.contains(target)) {
                                out.println(target + " is a shell builtin");
                            } else {
                                String execPath = findInPath(target);
                                if (execPath != null) {
                                    out.println(target + " is " + execPath);
                                } else {
                                    System.out.println(target + ": not found"); 
                                }
                            }
                        }
                    }
                    // Handle external programs and unknown commands
                    else {
                        String execPath = findInPath(command);
                        
                        if (execPath != null) {
                            try {
                                ProcessBuilder pb = new ProcessBuilder(parsedArgs);
                                pb.directory(new File(System.getProperty("user.dir")));
                                
                                // Handle explicit standard output redirection
                                if (stdoutFile != null) {
                                    if (appendStdout) {
                                        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(stdoutFile)));
                                    } else {
                                        pb.redirectOutput(new File(stdoutFile));
                                    }
                                } else {
                                    pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                                }
                                
                                // Handle explicit standard error redirection
                                if (stderrFile != null) {
                                    if (appendStderr) {
                                        pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(stderrFile)));
                                    } else {
                                        pb.redirectError(new File(stderrFile));
                                    }
                                } else {
                                    pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                                }
                                
                                pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                                
                                Process process = pb.start();
                                process.waitFor(); 
                            } catch (Exception e) {
                                System.out.println("Error executing program: " + e.getMessage());
                            }
                        } else {
                            System.out.println(command + ": command not found");
                        }
                    }
                } finally {
                    // Ensure we release the file locks if we opened custom streams
                    if (out != System.out) out.close();
                    if (err != System.err) err.close();
                }
            } else {
                // --- MULTIPLE COMMANDS: PIPELINE EXECUTION ---
                List<ProcessBuilder> builders = new ArrayList<>();
                boolean validPipeline = true;

                for (int i = 0; i < pipelineArgs.size(); i++) {
                    List<String> parsedArgs = pipelineArgs.get(i);
                    if (parsedArgs.isEmpty()) {
                        validPipeline = false;
                        break;
                    }

                    String stdoutFile = null;
                    String stderrFile = null;
                    boolean appendStdout = false;
                    boolean appendStderr = false;

                    for (int j = parsedArgs.size() - 2; j >= 0; j--) {
                        String arg = parsedArgs.get(j);
                        if (arg.equals(">") || arg.equals("1>")) {
                            stdoutFile = parsedArgs.get(j + 1);
                            appendStdout = false;
                            parsedArgs.remove(j + 1);
                            parsedArgs.remove(j);
                        } else if (arg.equals(">>") || arg.equals("1>>")) {
                            stdoutFile = parsedArgs.get(j + 1);
                            appendStdout = true;
                            parsedArgs.remove(j + 1);
                            parsedArgs.remove(j);
                        } else if (arg.equals("2>")) {
                            stderrFile = parsedArgs.get(j + 1);
                            appendStderr = false;
                            parsedArgs.remove(j + 1);
                            parsedArgs.remove(j);
                        } else if (arg.equals("2>>")) {
                            stderrFile = parsedArgs.get(j + 1);
                            appendStderr = true;
                            parsedArgs.remove(j + 1);
                            parsedArgs.remove(j);
                        }
                    }

                    String commandName = parsedArgs.get(0);
                    String execPath = findInPath(commandName);
                    
                    if (execPath != null) {
                        parsedArgs.set(0, execPath);
                    } 
                    
                    ProcessBuilder pb = new ProcessBuilder(parsedArgs);
                    pb.directory(new File(System.getProperty("user.dir")));

                    if (stderrFile != null) {
                        File f = new File(stderrFile);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        if (appendStderr) {
                            pb.redirectError(ProcessBuilder.Redirect.appendTo(f));
                        } else {
                            pb.redirectError(f);
                        }
                    } else {
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    }

                    // Inherit stdout only for the LAST process in the pipeline (or if explicitly redirected)
                    if (stdoutFile != null) {
                        File f = new File(stdoutFile);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        if (appendStdout) {
                            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(f));
                        } else {
                            pb.redirectOutput(f);
                        }
                    } else if (i == pipelineArgs.size() - 1) {
                        pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    }

                    // Inherit stdin only for the FIRST process in the pipeline
                    if (i == 0) {
                        pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                    }

                    builders.add(pb);
                }

                if (validPipeline && !builders.isEmpty()) {
                    try {
                        List<Process> processes = ProcessBuilder.startPipeline(builders);
                        
                        // We only wait for the LAST process to finish so continuously streaming processes 
                        // (like `tail -f`) properly handle SIGPIPE exceptions when their consumers die.
                        Process lastProcess = processes.get(processes.size() - 1);
                        lastProcess.waitFor();
                    } catch (Exception e) {
                        System.out.println("Error executing pipeline: " + e.getMessage());
                    }
                }
            }
        }
    }

    /**
     * Executes a terminal mode command. Explicitly targets /dev/tty so it succeeds
     * even if Java's standard input is a pipe, and silences output so test logs remain clean.
     */
    private static boolean setTerminal(String mode) {
        try {
            ProcessBuilder pb = new ProcessBuilder("sh", "-c", mode + " < /dev/tty");
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            return pb.start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean enableRawMode() {
        return setTerminal("stty raw -echo");
    }

    private static void disableRawMode() {
        setTerminal("stty sane"); 
    }

    /**
     * Finds the longest common prefix among a set of strings.
     */
    private static String findLongestCommonPrefix(Set<String> strings) {
        if (strings == null || strings.isEmpty()) return "";
        
        String prefix = strings.iterator().next();
        for (String s : strings) {
            while (!s.startsWith(prefix)) {
                prefix = prefix.substring(0, prefix.length() - 1);
                if (prefix.isEmpty()) return "";
            }
        }
        return prefix;
    }

    /**
     * Reads a line from standard input byte-by-byte. Because the terminal is in raw mode,
     * we manually handle character echoing, Enter (\r\n), backspaces, and tab autocompletion.
     */
    private static String readLineWithAutocomplete(Set<String> builtins) throws Exception {
        StringBuilder inputBuffer = new StringBuilder();
        int tabCount = 0; // State variable to track consecutive tabs
        
        while (true) {
            int b = System.in.read();
            if (b < 0) { // EOF
                return inputBuffer.length() > 0 ? inputBuffer.toString() : null;
            }
            
            char c = (char) b;

            if (c == '\n' || c == '\r') {
                tabCount = 0; // Reset
                System.out.print("\r\n");
                System.out.flush();
                return inputBuffer.toString();
            } else if (c == '\t') {
                String current = inputBuffer.toString();
                
                // If the user is already typing arguments, handle file/directory completion
                int lastSpaceIndex = current.lastIndexOf(' ');
                if (lastSpaceIndex >= 0) {
                    String pathArg = current.substring(lastSpaceIndex + 1);
                    
                    File searchDir;
                    String prefix;
                    
                    int lastSlashIndex = pathArg.lastIndexOf('/');
                    if (lastSlashIndex >= 0) {
                        // Includes nested directories
                        String baseDirPath = pathArg.substring(0, lastSlashIndex + 1); // e.g., "path/to/"
                        prefix = pathArg.substring(lastSlashIndex + 1); // e.g., "f"
                        
                        Path currentPath = Paths.get(System.getProperty("user.dir"));
                        searchDir = currentPath.resolve(baseDirPath).toFile();
                    } else {
                        // Current directory only
                        prefix = pathArg;
                        searchDir = new File(System.getProperty("user.dir"));
                    }
                    
                    List<File> matches = new ArrayList<>(); // Store File objects to check isDirectory later
                    if (searchDir.exists() && searchDir.isDirectory()) {
                        File[] files = searchDir.listFiles();
                        if (files != null) {
                            for (File f : files) {
                                if (f.getName().startsWith(prefix)) {
                                    matches.add(f);
                                }
                            }
                        }
                    }
                    
                    if (matches.size() == 1) {
                        tabCount = 0; // Reset for single match completions
                        File match = matches.get(0);
                        String matchName = match.getName();
                        
                        // Append a slash for directories, or a space for normal files
                        String suffix = match.isDirectory() ? "/" : " ";
                        
                        // The completion is just the missing remainder of the filename + the suffix
                        String completion = matchName.substring(prefix.length()) + suffix;
                        System.out.print(completion);
                        System.out.flush();
                        inputBuffer.append(completion);
                    } else if (matches.size() > 1) {
                        Set<String> rawNames = new HashSet<>();
                        List<String> displayNames = new ArrayList<>();

                        for (File f : matches) {
                            rawNames.add(f.getName());
                            if (f.isDirectory()) {
                                displayNames.add(f.getName() + "/");
                            } else {
                                displayNames.add(f.getName());
                            }
                        }

                        String lcp = findLongestCommonPrefix(rawNames);

                        if (lcp.length() > prefix.length()) {
                            // We can advance the prefix further. Complete it without appending a space.
                            String completion = lcp.substring(prefix.length());
                            System.out.print(completion);
                            System.out.flush();
                            inputBuffer.append(completion);
                            tabCount = 0; // Reset because we made progress
                        } else {
                            // Can't advance the prefix. Handle double-tab logic.
                            tabCount++; 
                            
                            if (tabCount == 1) {
                                // First tab: Ring the bell
                                System.out.print("\007"); 
                                System.out.flush();
                            } else if (tabCount >= 2) {
                                // Second tab: Print matches
                                System.out.print("\r\n");
                                
                                Collections.sort(displayNames); // Alphabetical sort
                                
                                // Print separated by two spaces
                                System.out.print(String.join("  ", displayNames) + "\r\n");
                                
                                // Reprint the prompt and the current buffer
                                System.out.print("$ " + current);
                                System.out.flush();
                                
                                tabCount = 0; // Reset so the next tab rings the bell again
                            }
                        }
                    } else {
                        // 0 matches (or ambiguous for now) -> Ring the bell, don't modify input
                        tabCount = 0; // Reset
                        System.out.print("\007"); 
                        System.out.flush();
                    }
                } else {
                    Set<String> matches = new HashSet<>();
                    
                    // 1. Check all built-in commands
                    for (String t : builtins) {
                        if (t.startsWith(current)) {
                            matches.add(t);
                        }
                    }
                    
                    // 2. Check all executables in PATH
                    String pathEnv = System.getenv("PATH");
                    if (pathEnv != null) {
                        String[] paths = pathEnv.split(File.pathSeparator);
                        for (String dirPath : paths) {
                            File dir = new File(dirPath);
                            if (dir.exists() && dir.isDirectory()) {
                                File[] files = dir.listFiles();
                                if (files != null) {
                                    for (File f : files) {
                                        if (f.getName().startsWith(current) && f.isFile() && f.canExecute()) {
                                            matches.add(f.getName());
                                        }
                                    }
                                }
                            }
                        }
                    }
                    
                    // 3. Handle Autocomplete logic based on matches
                    if (matches.size() == 1) {
                        tabCount = 0; // Reset
                        String match = matches.iterator().next();
                        String completion = match.substring(current.length()) + " ";
                        System.out.print(completion);
                        System.out.flush();
                        inputBuffer.append(completion);
                    } else if (matches.size() > 1) {
                        String lcp = findLongestCommonPrefix(matches);
                        
                        if (lcp.length() > current.length()) {
                            // We can advance the prefix further. Complete it without appending a space.
                            String completion = lcp.substring(current.length());
                            System.out.print(completion);
                            System.out.flush();
                            inputBuffer.append(completion);
                            tabCount = 0; // Reset because we made progress
                        } else {
                            // Can't advance the prefix. Handle double-tab logic.
                            tabCount++; 
                            
                            if (tabCount == 1) {
                                // First tab: Ring the bell
                                System.out.print("\007"); 
                                System.out.flush();
                            } else if (tabCount >= 2) {
                                // Second tab: Print matches
                                System.out.print("\r\n");
                                
                                List<String> sortedMatches = new ArrayList<>(matches);
                                Collections.sort(sortedMatches); // Alphabetical sort
                                
                                // Print separated by two spaces
                                System.out.print(String.join("  ", sortedMatches) + "\r\n");
                                
                                // Reprint the prompt and the current buffer
                                System.out.print("$ " + current);
                                System.out.flush();
                                
                                tabCount = 0; // Reset so the next tab rings the bell again
                            }
                        }
                    } else {
                        // Ambiguous or no match: Ring the bell
                        tabCount = 0; // Reset
                        System.out.print("\007"); 
                        System.out.flush();
                    }
                }
            } else if (b == 127 || b == 8) { // Backspace or DEL
                tabCount = 0; // Reset
                if (inputBuffer.length() > 0) {
                    inputBuffer.deleteCharAt(inputBuffer.length() - 1);
                    System.out.print("\b \b");
                    System.out.flush();
                }
            } else if (b >= 32 && b <= 126) { // Printable characters
                tabCount = 0; // Reset
                inputBuffer.append(c);
                System.out.print(c);
                System.out.flush();
            }
        }
    }

    /**
     * Parses the raw input string into a list of arguments for a pipeline.
     * Handles single/double quotes, spaces, tabs, and specific backslash escapes.
     * It splits into multiple commands whenever an unquoted '|' is encountered.
     */
    private static List<List<String>> parsePipeline(String input) {
        List<List<String>> pipeline = new ArrayList<>();
        List<String> currentCommandArgs = new ArrayList<>();
        StringBuilder currentArg = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean inArg = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            // Handle backslash escaping OUTSIDE of quotes
            if (!inSingleQuotes && !inDoubleQuotes && c == '\\') {
                if (i + 1 < input.length()) {
                    currentArg.append(input.charAt(i + 1));
                    inArg = true;
                    i++; 
                }
                continue;
            }

            // Handle backslash escaping INSIDE double quotes
            if (inDoubleQuotes && c == '\\') {
                if (i + 1 < input.length()) {
                    char nextChar = input.charAt(i + 1);
                    if (nextChar == '"' || nextChar == '\\' || nextChar == '$' || nextChar == '`' || nextChar == '\n') {
                        currentArg.append(nextChar);
                        i++; 
                    } else {
                        currentArg.append('\\');
                    }
                } else {
                    currentArg.append('\\');
                }
                inArg = true;
                continue;
            }

            if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                inArg = true; 
            } else if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                inArg = true;
            } else if (c == '|' && !inSingleQuotes && !inDoubleQuotes) {
                // Pipeline operator hit
                if (inArg) {
                    currentCommandArgs.add(currentArg.toString());
                    currentArg.setLength(0);
                    inArg = false;
                }
                pipeline.add(currentCommandArgs);
                currentCommandArgs = new ArrayList<>();
            } else if ((c == ' ' || c == '\t') && !inSingleQuotes && !inDoubleQuotes) {
                if (inArg) {
                    currentCommandArgs.add(currentArg.toString());
                    currentArg.setLength(0);
                    inArg = false;
                }
            } else {
                currentArg.append(c);
                inArg = true;
            }
        }

        if (inArg) {
            currentCommandArgs.add(currentArg.toString());
        }
        
        // Always push the final command segment (ignores trailing empty pipes automatically)
        if (!currentCommandArgs.isEmpty() || pipeline.isEmpty()) {
            pipeline.add(currentCommandArgs);
        }

        return pipeline;
    }

    /**
     * Helper method to search for an executable in the system PATH.
     */
    private static String findInPath(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }

        String[] paths = pathEnv.split(File.pathSeparator);

        for (String dir : paths) {
            File file = new File(dir, command);
            if (file.exists() && file.isFile() && file.canExecute()) {
                return file.getAbsolutePath();
            }
        }

        return null;
    }
}