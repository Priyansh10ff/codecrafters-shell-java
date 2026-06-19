import java.io.File;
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

            // 1. Parse the input string into a list of arguments, respecting quotes
            List<String> parsedArgs = parseInput(input);
            if (parsedArgs.isEmpty()) {
                continue;
            }

            String command = parsedArgs.get(0);

            // 2. Handle exit command
            if (command.equals("exit")) {
                break;
            } 
            // 3. Handle echo command
            else if (command.equals("echo")) {
                // Join the arguments back together with a single space. 
                // Because parsedArgs handles quotes properly, multiple spaces inside quotes 
                // are preserved as a single argument, while spaces outside quotes are discarded.
                System.out.println(String.join(" ", parsedArgs.subList(1, parsedArgs.size())));
            } 
            // 4. Handle pwd command
            else if (command.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));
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
                        System.out.println(target + " is a shell builtin");
                    } else {
                        String execPath = findInPath(target);
                        if (execPath != null) {
                            System.out.println(target + " is " + execPath);
                        } else {
                            System.out.println(target + ": not found");
                        }
                    }
                }
            }
            // 7. Handle external programs and unknown commands
            else {
                String execPath = findInPath(command);
                
                if (execPath != null) {
                    try {
                        // Pass the properly parsed arguments directly to ProcessBuilder.
                        // It natively understands how to pass arguments with spaces safely to the OS!
                        ProcessBuilder pb = new ProcessBuilder(parsedArgs);
                        pb.directory(new File(System.getProperty("user.dir")));
                        pb.inheritIO(); 
                        
                        Process process = pb.start();
                        process.waitFor(); 
                    } catch (Exception e) {
                        System.out.println("Error executing program: " + e.getMessage());
                    }
                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }
    }

    /**
     * Parses the raw input string into a list of arguments.
     * It handles single quotes, preserves spaces inside quotes, ignores empty quotes,
     * collapses consecutive spaces outside quotes, and concatenates adjacent strings.
     */
    private static List<String> parseInput(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder currentArg = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inArg = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '\'') {
                // Toggle the quote state
                inSingleQuotes = !inSingleQuotes;
                inArg = true; // Even an empty quote initiates an argument segment
            } else if (c == ' ' && !inSingleQuotes) {
                // If we hit a space outside of quotes, and we're currently building an argument,
                // that argument is complete. Add it to the list and reset.
                if (inArg) {
                    args.add(currentArg.toString());
                    currentArg.setLength(0);
                    inArg = false;
                }
            } else {
                // Append standard characters (or spaces inside quotes) to the current argument
                currentArg.append(c);
                inArg = true;
            }
        }

        // Add the final argument if the string didn't end with a space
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