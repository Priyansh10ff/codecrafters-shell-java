import java.io.ByteArrayOutputStream;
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
    
    static class Command {
        List<String> args;
        boolean isBuiltin;
        String stdoutFile = null;
        String stderrFile = null;
        boolean appendStdout = false;
        boolean appendStderr = false;

        public Command(List<String> rawArgs) {
            this.args = new ArrayList<>(rawArgs);
            
            // Extract redirection operators if they exist (looping backwards to safely remove elements)
            for (int i = this.args.size() - 2; i >= 0; i--) {
                String arg = this.args.get(i);
                if (arg.equals(">") || arg.equals("1>")) {
                    stdoutFile = this.args.get(i + 1);
                    appendStdout = false;
                    this.args.remove(i + 1);
                    this.args.remove(i);
                } else if (arg.equals(">>") || arg.equals("1>>")) {
                    stdoutFile = this.args.get(i + 1);
                    appendStdout = true;
                    this.args.remove(i + 1);
                    this.args.remove(i);
                } else if (arg.equals("2>")) {
                    stderrFile = this.args.get(i + 1);
                    appendStderr = false;
                    this.args.remove(i + 1);
                    this.args.remove(i);
                } else if (arg.equals("2>>")) {
                    stderrFile = this.args.get(i + 1);
                    appendStderr = true;
                    this.args.remove(i + 1);
                    this.args.remove(i);
                }
            }
            if (!this.args.isEmpty()) {
                this.isBuiltin = Set.of("echo", "exit", "type", "pwd", "cd").contains(this.args.get(0));
            }
        }
    }

    public static void main(String[] args) throws Exception {

        Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd");

        // Dynamically detect if we are running in an interactive terminal by testing standard input
        boolean isInteractive = enableRawMode();
        if (isInteractive) {
            disableRawMode(); // Reset it until we enter the loop
        }
        
        Scanner scanner = isInteractive ? null : new Scanner(System.in);

        while (true) {
            String input;
            
            if (isInteractive) {
                // Enable raw mode BEFORE printing the prompt to prevent the OS from auto-echoing
                // the automated test runner's lightning-fast input.
                enableRawMode();
                try {
                    System.out.print("$ ");
                    System.out.flush(); 
                    input = readLineWithAutocomplete(builtins);
                } finally {
                    // Always restore the terminal before executing commands
                    disableRawMode();
                }
            } else {
                // Input is piped or stty failed. Read the line normally using Scanner.
                System.out.print("$ ");
                System.out.flush(); 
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

            List<Command> cmds = new ArrayList<>();
            for (List<String> pa : pipelineArgs) {
                Command cmd = new Command(pa);
                if (!cmd.args.isEmpty()) {
                    cmds.add(cmd);
                }
            }
            if (cmds.isEmpty()) continue;

            byte[] builtinOutput = null;
            int i = 0;
            boolean shellRunning = true;

            // Pipeline Execution Engine
            while (i < cmds.size()) {
                Command cmd = cmds.get(i);

                if (cmd.isBuiltin) {
                    // --- CHUNK: BUILTIN COMMAND ---
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    PrintStream outStream;
                    PrintStream errStream;

                    if (cmd.stdoutFile != null) {
                        File f = new File(cmd.stdoutFile);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        outStream = new PrintStream(new FileOutputStream(f, cmd.appendStdout));
                    } else if (i == cmds.size() - 1) {
                        outStream = System.out;
                    } else {
                        outStream = new PrintStream(baos); // Buffer output to pass to next pipeline stage
                    }

                    if (cmd.stderrFile != null) {
                        File f = new File(cmd.stderrFile);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        errStream = new PrintStream(new FileOutputStream(f, cmd.appendStderr));
                    } else {
                        errStream = System.err;
                    }

                    shellRunning = executeBuiltin(cmd, outStream, errStream, builtins);
                    
                    if (outStream != System.out && cmd.stdoutFile == null) {
                        outStream.flush();
                        builtinOutput = baos.toByteArray();
                    } else {
                        builtinOutput = null;
                    }

                    if (outStream != System.out) outStream.close();
                    if (errStream != System.err) errStream.close();

                    if (!shellRunning) {
                        break;
                    }

                    i++;
                } else {
                    // --- CHUNK: EXTERNAL COMMANDS ---
                    // Gather all contiguous external commands for OS-level pipelining
                    int startExt = i;
                    while (i < cmds.size() && !cmds.get(i).isBuiltin) {
                        i++;
                    }
                    int endExt = i;

                    List<ProcessBuilder> pbs = new ArrayList<>();
                    boolean missingCommand = false;

                    for (int j = startExt; j < endExt; j++) {
                        Command eCmd = cmds.get(j);

                        String execPath = findInPath(eCmd.args.get(0));
                        if (execPath != null) {
                            eCmd.args.set(0, execPath);
                        } else {
                            System.out.println(eCmd.args.get(0) + ": command not found");
                            missingCommand = true;
                            break;
                        }

                        ProcessBuilder pb = new ProcessBuilder(eCmd.args);
                        pb.directory(new File(System.getProperty("user.dir")));

                        // Handle stderror
                        if (eCmd.stderrFile != null) {
                            File f = new File(eCmd.stderrFile);
                            if (f.getParentFile() != null) f.getParentFile().mkdirs();
                            pb.redirectError(eCmd.appendStderr ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }

                        // Handle stdout linking
                        if (eCmd.stdoutFile != null) {
                            File f = new File(eCmd.stdoutFile);
                            if (f.getParentFile() != null) f.getParentFile().mkdirs();
                            pb.redirectOutput(eCmd.appendStdout ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
                        } else if (j == endExt - 1) {
                            if (j == cmds.size() - 1) {
                                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                            } else {
                                // Followed by a built-in which doesn't read standard input. Discard to prevent OS buffer blocking.
                                pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                            }
                        }

                        // Handle stdin linking
                        if (j == startExt) {
                            if (j == 0) {
                                pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                            } else {
                                pb.redirectInput(ProcessBuilder.Redirect.PIPE);
                            }
                        }

                        pbs.add(pb);
                    }

                    if (missingCommand) {
                        builtinOutput = null; // Flush pipe
                        continue;
                    }

                    try {
                        List<Process> processes = ProcessBuilder.startPipeline(pbs);

                        // If preceded by a built-in, feed its captured output into the first external process's stdin
                        if (startExt > 0 && builtinOutput != null) {
                            Process first = processes.get(0);
                            first.getOutputStream().write(builtinOutput);
                            first.getOutputStream().close();
                        }

                        // Wait for the LAST process in this contiguous block to finish
                        Process last = processes.get(processes.size() - 1);
                        last.waitFor();
                        
                        builtinOutput = null; // External block has fully consumed the pipeline input
                    } catch (Exception e) {
                        System.out.println("Error executing pipeline: " + e.getMessage());
                    }
                }
            }

            if (!shellRunning) {
                break;
            }
        }
    }

    /**
     * Executes built-in command logic natively without forking a new process.
     */
    private static boolean executeBuiltin(Command cmd, PrintStream out, PrintStream err, Set<String> builtins) {
        String command = cmd.args.get(0);
        
        if (command.equals("exit")) {
            return false;
        } else if (command.equals("echo")) {
            out.println(String.join(" ", cmd.args.subList(1, cmd.args.size())));
        } else if (command.equals("pwd")) {
            out.println(System.getProperty("user.dir"));
        } else if (command.equals("cd")) {
            if (cmd.args.size() > 1) {
                String pathArg = cmd.args.get(1);
                String originalPathArg = pathArg; 
                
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
                    out.println("cd: " + originalPathArg + ": No such file or directory");
                }
            }
        } else if (command.equals("type")) {
            if (cmd.args.size() > 1) {
                String target = cmd.args.get(1);

                if (builtins.contains(target)) {
                    out.println(target + " is a shell builtin");
                } else {
                    String execPath = findInPath(target);
                    if (execPath != null) {
                        out.println(target + " is " + execPath);
                    } else {
                        out.println(target + ": not found"); 
                    }
                }
            }
        }
        return true;
    }

    /**
     * Reconfigures the terminal to raw mode. INHERITs standard input to safely fail 
     * if the test runner is piping input instead of allocating a true PTY.
     */
    private static boolean enableRawMode() {
        try {
            ProcessBuilder pb = new ProcessBuilder("sh", "-c", "stty raw -echo 2>/dev/null");
            pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
            return pb.start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void disableRawMode() {
        try {
            ProcessBuilder pb = new ProcessBuilder("sh", "-c", "stty sane 2>/dev/null");
            pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
            pb.start().waitFor();
        } catch (Exception e) {}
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