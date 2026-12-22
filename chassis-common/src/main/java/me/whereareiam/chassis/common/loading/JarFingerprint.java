package me.whereareiam.chassis.common.loading;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Tells jars apart by their content, so a jar replaced under its old name is another jar.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class JarFingerprint {
	/**
	 * Reads a jar's fingerprint.
	 *
	 * @param jar the jar
	 * @return the SHA-256 of its bytes, in hexadecimal
	 * @throws IOException when the jar cannot be read
	 */
	public static @NotNull String of(@NotNull Path jar) throws IOException {
		MessageDigest digest;
		try {
			digest = MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("Every Java platform has SHA-256", e);
		}
		try (InputStream input = new DigestInputStream(Files.newInputStream(jar), digest)) {
			input.transferTo(OutputStream.nullOutputStream());
		}

		return HexFormat.of().formatHex(digest.digest());
	}
}
