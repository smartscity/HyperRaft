package io.hyperraft.integration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * Creates an ephemeral localhost identity and explicit trust for acceptance tests.
 *
 * <p>Key material stays in the JUnit temporary directory. Neither the JVM nor
 * Node disables certificate or hostname verification.
 */
record TestTlsIdentity(SSLContext context, Path certificate) {
    /**
     * Generates a short-lived identity with the running JDK's bounded keytool process.
     */
    static TestTlsIdentity create(Path directory) throws Exception {
        Path storePath = directory.resolve("control.p12");
        Path certificate = directory.resolve("control.pem");
        String password = "acceptance-only";
        keytool(directory, "-genkeypair", "-alias", "control", "-keyalg", "RSA",
                "-keysize", "2048", "-validity", "2", "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-storetype", "PKCS12",
                "-keystore", storePath.toString(), "-storepass", password);
        keytool(directory, "-exportcert", "-rfc", "-alias", "control",
                "-keystore", storePath.toString(), "-storepass", password,
                "-file", certificate.toString());
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(storePath)) {
            store.load(input, password.toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(
                KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, password.toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return new TestTlsIdentity(context, certificate);
    }

    /**
     * Limits certificate generation and always reaps the owned child on failure.
     */
    private static void keytool(Path directory, String... arguments) throws Exception {
        var command = new java.util.ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(java.util.List.of(arguments));
        Path output = directory.resolve("keytool" + arguments[0] + ".log");
        Process process = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(output.toFile()).start();
        try {
            boolean exited = process.waitFor(20, TimeUnit.SECONDS);
            if (!exited || process.exitValue() != 0) {
                throw new IllegalStateException("test TLS identity " + arguments[0] + " failed: "
                        + (exited ? "exit=" + process.exitValue() : "timeout after 20 seconds")
                        + "; log=" + output + "\n" + Files.readString(output));
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }
}
