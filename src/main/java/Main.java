import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);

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
            // 3. Handle unknown commands
            else {
                System.out.println(input + ": command not found");
            }
        }
    }
}
