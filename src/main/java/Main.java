import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Scanner;
import java.util.Set;

public class Main {
    public static void main(String[] args) throws Exception {

        Scanner sc = new Scanner(System.in);
        Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd");

        while (true) {
            System.out.print("$ ");
            String input = sc.nextLine();

            // 1. Handle exit command
            if (input.equals("exit") || input.startsWith("exit ")) {
                break;
            } 
            // 2. Handle echo command
            else if (input.startsWith("echo ")) {
                System.out.println(input.substring(5));
            } 
            // 3. Handle pwd command
            else if (input.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));
            }
            // 4. Handle cd command
            else if (input.startsWith("cd ")) {
                String pathArg = input.substring(3).trim();
                
                // Get the current working directory
                Path currentPath = Paths.get(System.getProperty("user.dir"));
                
                // resolve() appends the relative path (or replaces if pathArg is absolute)
                // normalize() cleans up redundancies like /usr/./bin or /usr/local/../../
                Path resolvedPath = currentPath.resolve(pathArg).normalize();

                if (Files.exists(resolvedPath) && Files.isDirectory(resolvedPath)) {
                    // Update our shell's state
                    System.setProperty("user.dir", resolvedPath.toString());
                } else {
                    // Print exact error message requested by the tests
                    System.out.println("cd: " + pathArg + ": No such file or directory");
                }
            }
            // 5. Handle type command
            else if (input.startsWith("type ")) {
                String command = input.substring(5);

                if (builtins.contains(command)) {
                    System.out.println(command + " is a shell builtin");
                    continue;
                } 

                String execPath = findInPath(command);
                if (execPath != null) {
                    System.out.println(command + " is " + execPath);
                } else {
                    System.out.println(command + ": not found");
                }
            }
            // 6. Handle external programs and unknown commands
            else {
                // Split the input into the command and its arguments
                String[] parts = input.split(" ");
                String command = parts[0];

                String execPath = findInPath(command);
                
                if (execPath != null) {
                    try {
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        
                        // CRITICAL: Ensure external programs run in our current tracked directory!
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