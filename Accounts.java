import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class Accounts {
    enum Role { ADMIN, MECHANIC }
    record Account(String username, Role role, byte[] salt, byte[] hash) {}

    static Account create(String username, Role role, char[] password) {
        Entity.validId(username);
        if (password.length < 12 || password.length > 128) {
            throw new ShopException("Password must be 12–128 characters.");
        }
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return new Account(username, role, salt, hash(password, salt));
    }

    static boolean matches(Account account, char[] password) {
        return password.length <= 128 && MessageDigest.isEqual(account.hash(), hash(password, account.salt()));
    }

    private static byte[] hash(char[] password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, 600_000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Password hashing unavailable", e);
        } finally {
            spec.clearPassword();
        }
    }
}
