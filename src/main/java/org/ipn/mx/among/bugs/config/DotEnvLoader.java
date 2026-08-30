package org.ipn.mx.among.bugs.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class DotEnvLoader {

	private DotEnvLoader() {
	}

	public static void load() {
		Path envFile = findEnvFile();
		if (envFile == null) {
			return;
		}

		try {
			List<String> lines = Files.readAllLines(envFile);
			for (String line : lines) {
				String trimmed = line.trim();
				if (trimmed.isEmpty() || trimmed.startsWith("#")) {
					continue;
				}

				int separatorIndex = trimmed.indexOf('=');
				if (separatorIndex <= 0) {
					continue;
				}

				String key = trimmed.substring(0, separatorIndex).trim();
				String value = trimmed.substring(separatorIndex + 1).trim();

				if (System.getenv(key) == null && System.getProperty(key) == null) {
					System.setProperty(key, value);
				}
			}
		} catch (IOException ignored) {
			// optional local config
		}
	}

	private static Path findEnvFile() {
		Path current = Path.of("").toAbsolutePath().normalize();
		for (int i = 0; i < 3; i++) {
			Path candidate = current.resolve(".env");
			if (Files.exists(candidate)) {
				return candidate;
			}
			current = current.getParent();
			if (current == null) {
				break;
			}
		}
		return null;
	}
}
