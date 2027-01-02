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
 * <li>GET /trees: list all family trees</li>
 * <li>POST /trees: create a family tree</li>
 * <li>GET /trees/{treeId}: metadata of a tree</li>
 * <li>PUT /trees/{treeId}: update name / description</li>
 * <li>DELETE /trees/{treeId}: delete a tree</li>
 * <li>GET /trees/{treeId}/tree: current family tree as JSON</li>
 * <li>GET /trees/{treeId}/config: WebSocket connection parameters</li>
 * <li>GET /trees/{treeId}/images/{fileName}: serve a stored person image</li>
 * <li>POST /trees/{treeId}/images: store an image file</li>
 * <li>POST /trees/{treeId}/persons: add a person</li>
 * <li>PUT /trees/{treeId}/persons/{personId}: update a person</li>
 * <li>POST /trees/{treeId}/parent-child: add a parent-child relation</li>
 * <li>POST /trees/{treeId}/partnerships: add a partnership</li>
 * </ul>
 * The legacy endpoints without tree id operate on the default tree.
 */
public class FamilyTreeApiServlet extends HttpServlet {

	private static final long serialVersionUID = 1L;
	private static final String IMAGE_PATH_PREFIX = "/images/";
	private static final String PERSONS_PATH_PREFIX = "/persons/";
	private static final String TREES_PATH = "/trees";
	private static final String TREES_PREFIX = "/trees/";

	private final FamilyTreeManager manager;
	private final OgemaLogger logger;

	public FamilyTreeApiServlet(FamilyTreeManager manager, OgemaLogger logger) {
		this.manager = manager;
		this.logger = logger;
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		final String path = normalizePath(req.getPathInfo());
		try {
			if (TREES_PATH.equals(path)) {
				writeJson(resp, HttpServletResponse.SC_OK, manager.listTreesJson());
				return;
			}
			final TreePath treePath = parseTreePath(path);
			if (treePath != null) {
				handleTreeGet(treePath, resp);
				return;
			}
			handleLegacyGet(path, resp);
		} catch (FamilyTreeManager.TreeNotFoundException e) {
			writeError(resp, HttpServletResponse.SC_NOT_FOUND, e.getMessage());
		} catch (RuntimeException e) {
			logger.error("Family tree API error on GET " + path, e);
			writeError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Interner Fehler");
		}
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		final String path = normalizePath(req.getPathInfo());
		try {
			if (TREES_PATH.equals(path)) {
				final JSONObject payload = readJson(req);
				writeJson(resp, HttpServletResponse.SC_CREATED, manager.createTree(payload));
				return;
			}
			final TreePath treePath = parseTreePath(path);
			if (treePath != null) {
				handleTreePost(treePath, req, resp);
				return;
			}
			handleLegacyPost(path, req, resp);
		} catch (FamilyTreeManager.TreeNotFoundException e) {
			writeError(resp, HttpServletResponse.SC_NOT_FOUND, e.getMessage());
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
		final String path = normalizePath(req.getPathInfo());
		try {
			final TreePath treePath = parseTreePath(path);
			if (treePath != null && treePath.subPath.startsWith(PERSONS_PATH_PREFIX)) {
				final String personId = treePath.subPath.substring(PERSONS_PATH_PREFIX.length());
				if (personId.isEmpty()) {
					writeError(resp, HttpServletResponse.SC_BAD_REQUEST, "Person-ID muss angegeben werden");
					return;
				}
				final JSONObject payload = readJson(req);
				writeJson(resp, HttpServletResponse.SC_OK,
						manager.getService(treePath.treeId).updatePerson(personId, payload));
				return;
			}
			if (treePath == null || !treePath.subPath.isEmpty()) {
				writeError(resp, HttpServletResponse.SC_METHOD_NOT_ALLOWED, "Methode nicht erlaubt");
				return;
			}
			final JSONObject payload = readJson(req);
			writeJson(resp, HttpServletResponse.SC_OK, manager.updateTree(treePath.treeId, payload));
		} catch (FamilyTreeManager.TreeNotFoundException e) {
			writeError(resp, HttpServletResponse.SC_NOT_FOUND, e.getMessage());
		} catch (FamilyTreeService.PersonNotFoundException e) {
			writeError(resp, HttpServletResponse.SC_NOT_FOUND, e.getMessage());
		} catch (IllegalArgumentException e) {
			writeError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
		} catch (JSONException e) {
			writeError(resp, HttpServletResponse.SC_BAD_REQUEST, "Ungültiges JSON: " + e.getMessage());
		} catch (RuntimeException e) {
			logger.error("Family tree API error on PUT " + path, e);
			writeError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Interner Fehler");
		}
	}

	@Override
	protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		final String path = normalizePath(req.getPathInfo());
		try {
			final TreePath treePath = parseTreePath(path);
			if (treePath == null || !treePath.subPath.isEmpty()) {
				writeError(resp, HttpServletResponse.SC_METHOD_NOT_ALLOWED, "Methode nicht erlaubt");
				return;
			}
			manager.deleteTree(treePath.treeId);
			final JSONObject result = new JSONObject();
			result.put("deleted", treePath.treeId);
			writeJson(resp, HttpServletResponse.SC_OK, result);
		} catch (FamilyTreeManager.TreeNotFoundException e) {
			writeError(resp, HttpServletResponse.SC_NOT_FOUND, e.getMessage());
		} catch (RuntimeException e) {
			logger.error("Family tree API error on DELETE " + path, e);
			writeError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Interner Fehler");
		}
	}

	private void handleTreeGet(TreePath treePath, HttpServletResponse resp) throws IOException {
		if (treePath.subPath.isEmpty()) {
			writeJson(resp, HttpServletResponse.SC_OK, manager.getTreeMetadataJson(treePath.treeId));
			return;
		}
		if ("/tree".equals(treePath.subPath)) {
			writeJson(resp, HttpServletResponse.SC_OK, manager.getService(treePath.treeId).toJson());
			return;
		}
		if ("/config".equals(treePath.subPath)) {
			writeJson(resp, HttpServletResponse.SC_OK, buildConfig(treePath.treeId));
			return;
		}
		if (treePath.subPath.startsWith(IMAGE_PATH_PREFIX)) {
			serveImage(manager.getImageStore(treePath.treeId),
					treePath.subPath.substring(IMAGE_PATH_PREFIX.length()), resp);
			return;
		}
		writeError(resp, HttpServletResponse.SC_NOT_FOUND, "Unbekannter Endpunkt: " + treePath.subPath);
	}

	private void handleTreePost(TreePath treePath, HttpServletRequest req, HttpServletResponse resp)
			throws IOException {
		if ("/images".equals(treePath.subPath)) {
			handleImageUpload(treePath.treeId, req, resp);
			return;
		}
		if (!"/persons".equals(treePath.subPath) && !"/parent-child".equals(treePath.subPath)
				&& !"/partnerships".equals(treePath.subPath)) {
			writeError(resp, HttpServletResponse.SC_NOT_FOUND, "Unbekannter Endpunkt: " + treePath.subPath);
			return;
		}
		final JSONObject payload = readJson(req);
		final JSONObject result;
		final FamilyTreeService service = manager.getService(treePath.treeId);
		if ("/persons".equals(treePath.subPath)) {
			result = service.addPerson(payload);
		}
		else if ("/parent-child".equals(treePath.subPath)) {
			result = service.addParentChildRelation(payload);
		}
		else {
			result = service.addPartnership(payload);
		}
		writeJson(resp, HttpServletResponse.SC_CREATED, result);
	}

	private void handleLegacyGet(String path, HttpServletResponse resp) throws IOException {
		if ("/config".equals(path)) {
			writeJson(resp, HttpServletResponse.SC_OK, buildConfig(requireDefaultTreeId()));
			return;
		}
		if ("/tree".equals(path) || "/".equals(path) || path.isEmpty()) {
			writeJson(resp, HttpServletResponse.SC_OK, manager.getService(null).toJson());
			return;
		}
		if (path.startsWith(IMAGE_PATH_PREFIX)) {
			serveImage(manager.getImageStore(null), path.substring(IMAGE_PATH_PREFIX.length()), resp);
			return;
		}
		writeError(resp, HttpServletResponse.SC_NOT_FOUND, "Unbekannter Endpunkt: " + path);
	}

	private void handleLegacyPost(String path, HttpServletRequest req, HttpServletResponse resp)
			throws IOException {
		if ("/images".equals(path)) {
			handleImageUpload(null, req, resp);
			return;
		}
		if (!"/persons".equals(path) && !"/parent-child".equals(path) && !"/partnerships".equals(path)) {
			writeError(resp, HttpServletResponse.SC_NOT_FOUND, "Unbekannter Endpunkt: " + path);
			return;
		}
		final JSONObject payload = readJson(req);
		final JSONObject result;
		final FamilyTreeService service = manager.getService(null);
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
	}

	private JSONObject buildConfig(String treeId) {
		final FamilyTreeService service = manager.getService(treeId);
		final JSONObject config = new JSONObject();
		config.put("treeId", service.getTreeId());
		config.put("treeName", service.getTreeName());
		config.put("websocketPort", service.getWebSocketPort());
		config.put("websocketPath", "/familytree");
		config.put("treeResource", service.getTreeResourcePath());
		return config;
	}

	private String requireDefaultTreeId() {
		final String defaultId = manager.getDefaultTreeId();
		if (defaultId == null) {
			throw new FamilyTreeManager.TreeNotFoundException("Kein Stammbaum vorhanden");
		}
		return defaultId;
	}

	private void handleImageUpload(String treeId, HttpServletRequest req, HttpServletResponse resp)
			throws IOException {
		final String originalName = req.getParameter("fileName");
		try {
			final FamilyTreeImageStore imageStore = manager.getImageStore(treeId);
			final String storedName = imageStore.store(req.getInputStream(), originalName);
			final String resolvedTreeId = treeId != null ? treeId : manager.getDefaultTreeId();
			final JSONObject result = new JSONObject();
			result.put("treeId", resolvedTreeId);
			result.put("fileName", storedName);
			result.put("url", "/api/trees/" + resolvedTreeId + "/images/" + storedName);
			writeJson(resp, HttpServletResponse.SC_CREATED, result);
		} catch (IllegalArgumentException e) {
			writeError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
		} catch (IOException e) {
			logger.error("Family tree image upload failed", e);
			writeError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Bild konnte nicht gespeichert werden");
		}
	}

	private void serveImage(FamilyTreeImageStore imageStore, String fileName, HttpServletResponse resp)
			throws IOException {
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

	private static TreePath parseTreePath(String path) {
		if (path == null || !path.startsWith(TREES_PREFIX)) {
			return null;
		}
		final String rest = path.substring(TREES_PREFIX.length());
		if (rest.isEmpty()) {
			return null;
		}
		final int slash = rest.indexOf('/');
		final String treeId = slash < 0 ? rest : rest.substring(0, slash);
		final String subPath = slash < 0 ? "" : rest.substring(slash);
		if (treeId.isEmpty()) {
			return null;
		}
		return new TreePath(treeId, subPath);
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

	private static final class TreePath {
		final String treeId;
		final String subPath;

		TreePath(String treeId, String subPath) {
			this.treeId = treeId;
			this.subPath = subPath;
		}
	}
}
