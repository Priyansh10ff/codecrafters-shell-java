import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.Set;

public class Main {
    public static void main(String[] args) throws Exception {

        Scanner sc = new Scanner(System.in);
        Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd");

        while (true) {
            System.out.print("$ ");
            String input = sc.nextLine();

            // 1. Parse the input string into a list of arguments, respecting quotes and escapes
            List<String> parsedArgs = parseInput(input);
            if (parsedArgs.isEmpty()) {
                continue;
            }

            String command = parsedArgs.get(0);

            // Extract redirection operators if they exist
            String redirectFile = null;
            int redirectIndex = -1;
            for (int i = 0; i < parsedArgs.size() - 1; i++) {
                String arg = parsedArgs.get(i);
                if (arg.equals(">") || arg.equals("1>")) {
                    redirectFile = parsedArgs.get(i + 1);
                    redirectIndex = i;
                    break;
                }
            }

            // Remove the > and the filename from the arguments so they aren't passed to the command
            if (redirectIndex != -1) {
                parsedArgs.remove(redirectIndex);
                parsedArgs.remove(redirectIndex);
            }

            // Determine output stream for built-in commands
            PrintStream out = System.out;
            if (builtins.contains(command) && redirectFile != null) {
                out = new PrintStream(new FileOutputStream(redirectFile));
            }

            try {
                // 2. Handle exit command
                if (command.equals("exit")) {
                    break;
                } 
                // 3. Handle echo command
                else if (command.equals("echo")) {
                    out.println(String.join(" ", parsedArgs.subList(1, parsedArgs.size())));
                } 
                // 4. Handle pwd command
                else if (command.equals("pwd")) {
                    out.println(System.getProperty("user.dir"));
                }
                // 5. Handle cd command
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
                // 6. Handle type command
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
                                System.out.println(target + ": not found"); // Error remains on terminal
                            }
                        }
                    }
                }
                // 7. Handle external programs and unknown commands
                else {
                    String execPath = findInPath(command);
                    
                    if (execPath != null) {
                        try {
                            ProcessBuilder pb = new ProcessBuilder(parsedArgs);
                            pb.directory(new File(System.getProperty("user.dir")));
                            
                            // Redirect output for external commands
                            if (redirectFile != null) {
                                pb.redirectOutput(new File(redirectFile));
                                pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                                pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                            } else {
                                pb.inheritIO(); 
                            }
                            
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
                // Ensure we release the file lock if we opened a custom stream
                if (out != System.out) {
                    out.close();
                }
            }
        }
    }

    /**
     * Parses the raw input string into a list of arguments.
     * Handles single/double quotes, spaces, tabs, and specific backslash escapes.
     */
    private static List<String> parseInput(String input) {
        List<String> args = new ArrayList<>();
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
            } else if ((c == ' ' || c == '\t') && !inSingleQuotes && !inDoubleQuotes) {
                if (inArg) {
                    args.add(currentArg.toString());
                    currentArg.setLength(0);
                    inArg = false;
                }
            } else {
                currentArg.append(c);
                inArg = true;
            }
        }

        if (inArg) {
            args.add(currentArg.toString());
        }

        return args;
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