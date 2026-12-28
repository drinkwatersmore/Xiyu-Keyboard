import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Seals an online-model preset (base URL, API key, model) under a password, for a private build:
 * the app's AI page unlocks it with the same password (RemotePreset.kt) and fills the settings.
 * Run: java tool/SealPreset.java OUT_FILE; reads KOTOMO_PRESET_PASSWORD, KOTOMO_PRESET_URL,
 * KOTOMO_PRESET_KEY and KOTOMO_PRESET_MODEL from the environment, so none of them lands in the
 * shell history or in the repository. The file never belongs in the repository either: it goes
 * into a local assets directory as `ai/remote_preset.bin`.
 *
 * <p>Format: "KTP1", 16 bytes of salt, 12 bytes of IV, then AES-256-GCM of the JSON
 * {"base_url","key","model"} under PBKDF2-HMAC-SHA256 (310,000 rounds) of the password.
 */
public final class SealPreset {
    public static void main(String[] args) throws Exception {
        String password = System.getenv("KOTOMO_PRESET_PASSWORD");
        String json = "{\"base_url\":\"" + esc(System.getenv("KOTOMO_PRESET_URL")) + "\",\"key\":\""
            + esc(System.getenv("KOTOMO_PRESET_KEY")) + "\",\"model\":\"" + esc(System.getenv("KOTOMO_PRESET_MODEL")) + "\"}";
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        random.nextBytes(salt);
        random.nextBytes(iv);
        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(new PBEKeySpec(password.toCharArray(), salt, 310_000, 256)).getEncoded();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] sealed = cipher.doFinal(json.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[4 + 16 + 12 + sealed.length];
        System.arraycopy("KTP1".getBytes(StandardCharsets.US_ASCII), 0, out, 0, 4);
        System.arraycopy(salt, 0, out, 4, 16);
        System.arraycopy(iv, 0, out, 20, 12);
        System.arraycopy(sealed, 0, out, 32, sealed.length);
        Path path = Path.of(args[0]);
        Files.createDirectories(path.getParent());
        Files.write(path, out);
        System.out.println("sealed " + out.length + " bytes");
    }

    private static String esc(String s) {
        if (s == null) throw new IllegalArgumentException("missing value");
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
