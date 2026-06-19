import java.io.File;
import java.util.Scanner;
import java.util.Set;

public class Main {
    public static void main(String[] args) throws Exception {

        Scanner sc = new Scanner(System.in);
        Set<String> builtins = Set.of("echo", "exit", "type");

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
            // 3. Handle type command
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
            // 4. Handle external programs and unknown commands
            else {
                // Split the input into the command and its arguments
                String[] parts = input.split(" ");
                String command = parts[0];

                String execPath = findInPath(command);
                
                if (execPath != null) {
                    try {
                        // Replace the command name with the absolute path we found
                        parts[0] = execPath;
                        
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        // inheritIO() attaches the child process's standard I/O 
                        // directly to our Java shell's standard I/O.
                        pb.inheritIO(); 
                        
                        Process process = pb.start();
                        process.waitFor(); // Wait for the external program to finish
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
     * Reuses the logic previously inside the 'type' command block.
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