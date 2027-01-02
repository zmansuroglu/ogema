/**
 * Copyright 2011-2018 Fraunhofer-Gesellschaft zur Förderung der angewandten Wissenschaften e.V.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.ogema.apps.familytree;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

import org.ogema.core.logging.OgemaLogger;

/**
 * Local storage for person images. Images are copied into a directory below
 * the OGEMA runtime data directory ({@code data/family-tree} by default) and
 * referenced by their file name only.
 */
public class FamilyTreeImageStore {

	public static final String DEFAULT_DIRECTORY = "data/family-tree";
	public static final String DIRECTORY_PROPERTY = "org.ogema.apps.familytree.image.dir";
	private static final int MAX_FILE_SIZE = 10 * 1024 * 1024;
	private static final int MAX_BASE_NAME_LENGTH = 80;

	private final File directory;
	private final OgemaLogger logger;

	public FamilyTreeImageStore(File directory, OgemaLogger logger) {
		this.directory = directory != null ? directory : new File(DEFAULT_DIRECTORY);
		this.logger = logger;
		ensureDirectory();
	}

	public File getDirectory() {
		return directory;
	}

	public void deleteAll() {
		deleteRecursively(directory);
	}

	private void deleteRecursively(File file) {
		if (file == null || !file.exists()) {
			return;
		}
		if (file.isDirectory()) {
			final File[] children = file.listFiles();
			if (children != null) {
				for (File child : children) {
					deleteRecursively(child);
				}
			}
		}
		if (!file.delete() && logger != null) {
			logger.warn("Could not delete family tree image file {}", file.getAbsolutePath());
		}
	}

	public final void ensureDirectory() {
		if (directory.exists()) {
			if (!directory.isDirectory() && logger != null) {
				logger.warn("Family tree image path {} is not a directory", directory.getAbsolutePath());
			}
			return;
		}
		if (!directory.mkdirs() && !directory.isDirectory() && logger != null) {
			logger.warn("Could not create family tree image directory {}", directory.getAbsolutePath());
		}
	}

	/**
	 * Resolves a stored image by file name. Returns {@code null} if the name is
	 * invalid or the file does not exist.
	 */
	public File resolve(String fileName) {
		if (fileName == null) {
			return null;
		}
		final String name = fileName.trim();
		if (name.isEmpty() || ".".equals(name) || "..".equals(name)
				|| name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
			return null;
		}
		final File file = new File(directory, name);
		if (!isInsideDirectory(file) || !file.isFile()) {
			return null;
		}
		return file;
	}

	/**
	 * Validates and stores an uploaded image. Returns the file name under which
	 * the image was stored.
	 */
	public synchronized String store(InputStream input, String originalFileName) throws IOException {
		if (input == null) {
			throw new IllegalArgumentException("Keine Bilddatei übermittelt");
		}
		ensureDirectory();
		final byte[] data = readLimited(input);
		if (data.length == 0) {
			throw new IllegalArgumentException("Die Bilddatei ist leer");
		}
		final String detectedExtension = detectExtension(data);
		if (detectedExtension == null) {
			throw new IllegalArgumentException("Nicht unterstütztes Bildformat (erlaubt: PNG, JPG, GIF, WEBP, BMP)");
		}
		final String extension = chooseExtension(originalFileName, detectedExtension);
		final String baseName = sanitizeBaseName(originalFileName, extension);
		final String fileName = chooseUniqueFileName(baseName, extension);
		final File target = new File(directory, fileName);
		if (!isInsideDirectory(target)) {
			throw new IOException("Ungültiger Zielpfad für Bilddatei");
		}
		try (FileOutputStream out = new FileOutputStream(target)) {
			out.write(data);
		}
		if (logger != null) {
			logger.info("Family tree: image stored as {}", target.getAbsolutePath());
		}
		return fileName;
	}

	public static boolean isSupportedFileName(String fileName) {
		return !"application/octet-stream".equals(contentTypeFor(fileName));
	}

	public static String contentTypeFor(String fileName) {
		final String extension = extensionOf(fileName);
		if ("png".equals(extension)) {
			return "image/png";
		}
		if ("jpg".equals(extension) || "jpeg".equals(extension)) {
			return "image/jpeg";
		}
		if ("gif".equals(extension)) {
			return "image/gif";
		}
		if ("webp".equals(extension)) {
			return "image/webp";
		}
		if ("bmp".equals(extension)) {
			return "image/bmp";
		}
		return "application/octet-stream";
	}

	private boolean isInsideDirectory(File file) {
		try {
			final String dirPath = directory.getCanonicalPath();
			final String filePath = file.getCanonicalPath();
			return filePath.startsWith(dirPath + File.separator);
		} catch (IOException e) {
			return false;
		}
	}

	private static byte[] readLimited(InputStream input) throws IOException {
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		final byte[] buffer = new byte[8192];
		int total = 0;
		int read;
		while ((read = input.read(buffer)) != -1) {
			total += read;
			if (total > MAX_FILE_SIZE) {
				throw new IllegalArgumentException("Bilddatei ist zu groß (maximal "
						+ (MAX_FILE_SIZE / (1024 * 1024)) + " MB)");
			}
			out.write(buffer, 0, read);
		}
		return out.toByteArray();
	}

	private static String detectExtension(byte[] data) {
		if (startsWith(data, new int[] { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A })) {
			return "png";
		}
		if (startsWith(data, new int[] { 0xFF, 0xD8, 0xFF })) {
			return "jpg";
		}
		if (data.length >= 6 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8'
				&& (data[4] == '7' || data[4] == '9') && data[5] == 'a') {
			return "gif";
		}
		if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
				&& data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
			return "webp";
		}
		if (data.length >= 2 && data[0] == 'B' && data[1] == 'M') {
			return "bmp";
		}
		return null;
	}

	private static String chooseExtension(String originalFileName, String detectedExtension) {
		if ("jpg".equals(detectedExtension) && originalFileName != null
				&& originalFileName.toLowerCase(Locale.ROOT).endsWith(".jpeg")) {
			return "jpeg";
		}
		return detectedExtension;
	}

	private static String sanitizeBaseName(String originalFileName, String extension) {
		String name = originalFileName != null ? originalFileName.trim() : "";
		final int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
		if (slash >= 0) {
			name = name.substring(slash + 1);
		}
		final int dot = name.lastIndexOf('.');
		if (dot > 0) {
			name = name.substring(0, dot);
		}
		final StringBuilder builder = new StringBuilder();
		for (int i = 0; i < name.length() && builder.length() < MAX_BASE_NAME_LENGTH; i++) {
			final char c = name.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
					|| c == '-' || c == '_') {
				builder.append(c);
			}
			else if (builder.length() > 0 && builder.charAt(builder.length() - 1) != '_') {
				builder.append('_');
			}
		}
		while (builder.length() > 0 && builder.charAt(builder.length() - 1) == '_') {
			builder.setLength(builder.length() - 1);
		}
		if (builder.length() == 0) {
			builder.append("bild");
		}
		return builder.toString() + "." + extension;
	}

	private String chooseUniqueFileName(String fileName, String extension) {
		if (!new File(directory, fileName).exists()) {
			return fileName;
		}
		final String suffix = "." + extension;
		final String base = fileName.endsWith(suffix)
				? fileName.substring(0, fileName.length() - suffix.length()) : fileName;
		for (int i = 1; i < 10000; i++) {
			final String candidate = base + "-" + i + suffix;
			if (!new File(directory, candidate).exists()) {
				return candidate;
			}
		}
		return base + "-" + System.currentTimeMillis() + suffix;
	}

	private static String extensionOf(String fileName) {
		if (fileName == null) {
			return "";
		}
		final int dot = fileName.lastIndexOf('.');
		if (dot < 0 || dot == fileName.length() - 1) {
			return "";
		}
		return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	private static boolean startsWith(byte[] data, int[] prefix) {
		if (data.length < prefix.length) {
			return false;
		}
		for (int i = 0; i < prefix.length; i++) {
			if ((data[i] & 0xFF) != prefix[i]) {
				return false;
			}
		}
		return true;
	}
}
