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
            if (input.equals("exit")) {
                break;
            } 
            // 2. Handle echo command (e.g., "$ echo hello")
            else if (input.startsWith("echo ")) {
                System.out.println(input.substring(5));
            } 
            else if(input.startsWith("type")){
                String command = input.substring(5);

                if (builtins.contains(command)) {
                    System.out.println(command + " is a shell builtin");
                } else {
                    System.out.println(command + ": not found");
                }
            }
            // 3. Handle unknown commands
            else {
                System.out.println(input + ": not found");
            }
        }
    }
}
