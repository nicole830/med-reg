import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

public class GenHash {
    public static void main(String[] args) {
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 17;
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        for (int i = 0; i < n; i++) {
            System.out.println(encoder.encode("123456"));
        }
    }
}
