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

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.json.JSONException;
import org.json.JSONObject;
import org.ogema.core.logging.OgemaLogger;

/**
 * HTTP interface for the family tree input view.
 * <ul>
 * <li>GET /tree: current family tree as JSON</li>
 * <li>GET /config: WebSocket connection parameters</li>
 * <li>GET /images/{fileName}: serve a stored person image</li>
 * <li>POST /images: store an image file</li>
 * <li>POST /persons: add a person</li>
 * <li>POST /parent-child: add a parent-child relation</li>
 * <li>POST /partnerships: add a partnership</li>
 * </ul>
 */
public class FamilyTreeApiServlet extends HttpServlet {

	private static final long serialVersionUID = 1L;
	private static final String IMAGE_PATH_PREFIX = "/images/";

	private final FamilyTreeService service;
	private final FamilyTreeImageStore imageStore;
	private final OgemaLogger logger;

	public FamilyTreeApiServlet(FamilyTreeService service, FamilyTreeImageStore imageStore, OgemaLogger logger) {
		this.service = service;
		this.imageStore = imageStore;
		this.logger = logger;
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		final String path = normalizePath(req.getPathInfo());
		try {
			if (path.startsWith(IMAGE_PATH_PREFIX)) {
				serveImage(path.substring(IMAGE_PATH_PREFIX.length()), resp);
				return;
			}
			if ("/config".equals(path)) {
				final JSONObject config = new JSONObject();
				config.put("websocketPort", service.getWebSocketPort());
				config.put("websocketPath", "/familytree");
				config.put("treeResource", service.getTreeResourcePath());
				writeJson(resp, HttpServletResponse.SC_OK, config);
			}
			else if ("/tree".equals(path) || "/".equals(path) || path.isEmpty()) {
				writeJson(resp, HttpServletResponse.SC_OK, service.toJson());
			}
			else {
				writeError(resp, HttpServletResponse.SC_NOT_FOUND, "Unbekannter Endpunkt: " + path);
			}
		} catch (RuntimeException e) {
			logger.error("Family tree API error on GET " + path, e);
			writeError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Interner Fehler");
		}
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		final String path = normalizePath(req.getPathInfo());
		try {
			if ("/images".equals(path)) {
				handleImageUpload(req, resp);
				return;
			}
			if (!"/persons".equals(path) && !"/parent-child".equals(path) && !"/partnerships".equals(path)) {
				writeError(resp, HttpServletResponse.SC_NOT_FOUND, "Unbekannter Endpunkt: " + path);
				return;
			}
			final JSONObject payload = readJson(req);
			final JSONObject result;
			if ("/persons".equals(path)) {
				result = service.addPerson(payload);
			}
			else if ("/parent-child".equals(path)) {
				result = service.addParentChildRelation(payload);
			}
			else {
				result = service.addPartnership(payload);
			}
			writeJson(resp, HttpServletResponse.SC_CREATED, result);
		} catch (IllegalArgumentException e) {
			writeError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
		} catch (JSONException e) {
			writeError(resp, HttpServletResponse.SC_BAD_REQUEST, "Ungültiges JSON: " + e.getMessage());
		} catch (RuntimeException e) {
			logger.error("Family tree API error on POST " + path, e);
			writeError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Interner Fehler");
		}
	}

	@Override
	protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		writeError(resp, HttpServletResponse.SC_METHOD_NOT_ALLOWED, "Methode nicht erlaubt");
	}

	@Override
	protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		writeError(resp, HttpServletResponse.SC_METHOD_NOT_ALLOWED, "Methode nicht erlaubt");
	}

	private void handleImageUpload(HttpServletRequest req, HttpServletResponse resp) throws IOException {
		final String originalName = req.getParameter("fileName");
		try {
			final String storedName = imageStore.store(req.getInputStream(), originalName);
			final JSONObject result = new JSONObject();
			result.put("fileName", storedName);
			result.put("url", "/api/images/" + storedName);
			writeJson(resp, HttpServletResponse.SC_CREATED, result);
		} catch (IllegalArgumentException e) {
			writeError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
		} catch (IOException e) {
			logger.error("Family tree image upload failed", e);
			writeError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Bild konnte nicht gespeichert werden");
		}
	}

	private void serveImage(String fileName, HttpServletResponse resp) throws IOException {
		final File file = imageStore.resolve(fileName);
		if (file == null) {
			writeError(resp, HttpServletResponse.SC_NOT_FOUND, "Bild nicht gefunden");
			return;
		}
		resp.setStatus(HttpServletResponse.SC_OK);
		resp.setContentType(FamilyTreeImageStore.contentTypeFor(file.getName()));
		resp.setHeader("X-Content-Type-Options", "nosniff");
		resp.setHeader("Cache-Control", "private, max-age=300");
		resp.setContentLength((int) file.length());
		try (InputStream in = new FileInputStream(file); OutputStream out = resp.getOutputStream()) {
			final byte[] buffer = new byte[8192];
			int read;
			while ((read = in.read(buffer)) != -1) {
				out.write(buffer, 0, read);
			}
		}
	}

	private static String normalizePath(String pathInfo) {
		if (pathInfo == null || pathInfo.isEmpty()) {
			return "";
		}
		String path = pathInfo;
		if (!path.startsWith("/")) {
			path = "/" + path;
		}
		while (path.length() > 1 && path.endsWith("/")) {
			path = path.substring(0, path.length() - 1);
		}
		return path;
	}

	private static JSONObject readJson(HttpServletRequest req) throws IOException {
		req.setCharacterEncoding("UTF-8");
		final StringBuilder builder = new StringBuilder();
		final BufferedReader reader = req.getReader();
		try {
			final char[] buffer = new char[1024];
			int read;
			while ((read = reader.read(buffer)) != -1) {
				builder.append(buffer, 0, read);
			}
		} finally {
			reader.close();
		}
		final String body = builder.toString().trim();
		if (body.isEmpty()) {
			throw new JSONException("Leerer Request-Body");
		}
		return new JSONObject(body);
	}

	private static void writeJson(HttpServletResponse resp, int status, JSONObject json) throws IOException {
		resp.setStatus(status);
		resp.setContentType("application/json;charset=UTF-8");
		resp.setCharacterEncoding("UTF-8");
		resp.getWriter().write(json.toString());
	}

	private static void writeError(HttpServletResponse resp, int status, String message) throws IOException {
		final JSONObject json = new JSONObject();
		json.put("error", message != null ? message : "Unbekannter Fehler");
		writeJson(resp, status, json);
	}
}
