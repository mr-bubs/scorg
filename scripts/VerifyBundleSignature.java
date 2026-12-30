import java.io.InputStream;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.jar.JarFile;

/** Verify every payload entry and the single expected signing identity of a signed AAB. */
public class VerifyBundleSignature {
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !args[1].matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Usage: bundle.aab expected-lowercase-sha256");
        }
        Set<String> names = new HashSet<>();
        int payloads = 0;
        try (JarFile jar = new JarFile(Path.of(args[0]).toFile(), true)) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String name = entry.getName();
                if (!names.add(name)) throw new SecurityException("Duplicate archive entry: " + name);
                if (entry.isDirectory()) continue;
                // Reading through EOF triggers the JAR cryptographic integrity check.
                try (InputStream in = jar.getInputStream(entry)) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
                String upper = name.toUpperCase(Locale.ROOT);
                if (upper.equals("META-INF/MANIFEST.MF")
                        || upper.matches("META-INF/[^/]+\\.(SF|RSA|DSA|EC)")
                        || upper.matches("META-INF/SIG-[^/]+")) continue;
                CodeSigner[] signers = entry.getCodeSigners();
                if (signers == null || signers.length != 1) {
                    throw new SecurityException("Missing or multiple signers: " + name);
                }
                Certificate certificate = signers[0].getSignerCertPath().getCertificates().get(0);
                String digest = HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
                if (!digest.equals(args[1])) {
                    throw new SecurityException("Unexpected signer: " + name);
                }
                payloads++;
            }
        }
        if (payloads == 0 || !names.contains("base/manifest/AndroidManifest.xml")
                || !names.contains("BundleConfig.pb")) {
            throw new SecurityException("Missing Android App Bundle payload");
        }
        System.out.println("Verified " + payloads + " signed AAB entries; SHA-256: " + args[1]);
    }
}
