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

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.json.JSONArray;
import org.json.JSONObject;
import org.ogema.core.application.ApplicationManager;
import org.ogema.core.logging.OgemaLogger;
import org.ogema.core.model.simple.StringResource;
import org.ogema.model.familytree.FamilyTree;

/**
 * Registry for all top-level {@link FamilyTree} resources managed by the app.
 * <p>
 * The resource name of a tree is used as its stable identifier. Each tree gets
 * its own service instance and image directory below the configured image base
 * directory.
 */
public class FamilyTreeManager {

	public interface TreeUpdateListener {
		void onTreeChanged(String treeId, String event, String entityId, String message);
	}

	public static class TreeNotFoundException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		public TreeNotFoundException(String message) {
			super(message);
		}
	}

	private static final String DEFAULT_TREE_RESOURCE_NAME = "familyTree";
	private static final String DEFAULT_TREE_DISPLAY_NAME = "Standard-Stammbaum";

	private final ApplicationManager appMan;
	private final OgemaLogger logger;
	private final File imageBaseDirectory;
	private final int webSocketPort;
	private final Object registryLock = new Object();
	private final Map<String, TreeContext> trees = new TreeMap<String, TreeContext>();
	private volatile TreeUpdateListener updateListener;

	public FamilyTreeManager(ApplicationManager appMan, File imageBaseDirectory, int webSocketPort,
			OgemaLogger logger) {
		this.appMan = appMan;
		this.logger = logger;
		this.imageBaseDirectory = imageBaseDirectory != null ? imageBaseDirectory
				: new File(FamilyTreeImageStore.DEFAULT_DIRECTORY);
		this.webSocketPort = webSocketPort;
		ensureBaseDirectory();
		loadTrees();
	}

	public void setUpdateListener(TreeUpdateListener listener) {
		this.updateListener = listener;
	}

	public int getTreeCount() {
		synchronized (registryLock) {
			return trees.size();
		}
	}

	public String getDefaultTreeId() {
		synchronized (registryLock) {
			return getDefaultTreeIdInternal();
		}
	}

	public JSONObject listTreesJson() {
		final JSONObject result = new JSONObject();
		final JSONArray array = new JSONArray();
		synchronized (registryLock) {
			for (TreeContext context : trees.values()) {
				array.put(context.service.toMetadataJson());
			}
			result.put("trees", array);
			final String defaultId = getDefaultTreeIdInternal();
			result.put("defaultTreeId", defaultId != null ? defaultId : JSONObject.NULL);
		}
		return result;
	}

	public JSONObject getTreeMetadataJson(String treeId) {
		return getContextOrThrow(treeId).service.toMetadataJson();
	}

	public FamilyTreeService getService(String treeId) {
		return getContextOrThrow(treeId).service;
	}

	public FamilyTreeImageStore getImageStore(String treeId) {
		return getContextOrThrow(treeId).imageStore;
	}

	public JSONObject createTree(JSONObject payload) {
		if (payload == null) {
			throw new IllegalArgumentException("JSON-Objekt erwartet");
		}
		final String name = optString(payload, "name");
		if (name.isEmpty()) {
			throw new IllegalArgumentException("Name des Stammbaums muss angegeben werden");
		}
		final String description = optString(payload, "description");
		final String resourceName = generateTreeResourceName();
		final FamilyTree tree = createTreeResource(resourceName, name, description);
		return getContextOrThrow(tree.getName()).service.toMetadataJson();
	}

	public JSONObject updateTree(String treeId, JSONObject payload) {
		return getContextOrThrow(treeId).service.updateMetadata(payload);
	}

	public void deleteTree(String treeId) {
		final TreeContext context;
		final String location;
		final String message;
		synchronized (registryLock) {
			context = trees.get(treeId);
			if (context == null) {
				throw new TreeNotFoundException("Stammbaum nicht gefunden: " + treeId);
			}
			location = context.tree.getLocation();
			message = context.service.buildMessage("treeDeleted", null);
			context.tree.delete();
			trees.remove(treeId);
		}
		notifyUpdate(treeId, "treeDeleted", location, message);
		context.imageStore.deleteAll();
		logger.info("Deleted family tree '{}'", treeId);
	}

	private void loadTrees() {
		final List<FamilyTree> existing = appMan.getResourceAccess().getToplevelResources(FamilyTree.class);
		synchronized (registryLock) {
			for (FamilyTree tree : existing) {
				registerTree(tree);
			}
			if (trees.isEmpty()) {
				try {
					createTreeResource(DEFAULT_TREE_RESOURCE_NAME, DEFAULT_TREE_DISPLAY_NAME, "");
				} catch (RuntimeException e) {
					logger.error("Could not create default family tree resource '{}'", DEFAULT_TREE_RESOURCE_NAME, e);
				}
			}
			migrateLegacyImages();
		}
	}

	private FamilyTree createTreeResource(String resourceName, String name, String description) {
		final FamilyTree tree = appMan.getResourceManagement().createResource(resourceName, FamilyTree.class);
		setString(tree.name(), name);
		setString(tree.description(), description);
		tree.activate(true);
		synchronized (registryLock) {
			registerTree(tree);
		}
		logger.info("Created family tree '{}' at {}", name, tree.getLocation());
		return tree;
	}

	private void registerTree(FamilyTree tree) {
		final String treeId = tree.getName();
		if (treeId == null || treeId.isEmpty() || trees.containsKey(treeId)) {
			return;
		}
		ensureTreeName(tree, treeId);
		final FamilyTreeImageStore imageStore = new FamilyTreeImageStore(
				new File(imageBaseDirectory, treeId), logger);
		final FamilyTreeService service = new FamilyTreeService(tree, imageStore, logger, webSocketPort);
		service.setUpdateListener(new FamilyTreeService.TreeUpdateListener() {
			@Override
			public void onTreeChanged(String event, String entityId, String message) {
				notifyUpdate(treeId, event, entityId, message);
			}
		});
		trees.put(treeId, new TreeContext(tree, service, imageStore));
		logger.info("Family tree '{}' registered at {}", treeId, tree.getLocation());
	}

	private void ensureTreeName(FamilyTree tree, String treeId) {
		final String existingName = tree.name().exists() ? safeValue(tree.name().getValue()) : "";
		if (existingName.isEmpty()) {
			final String displayName = DEFAULT_TREE_RESOURCE_NAME.equals(treeId)
					? DEFAULT_TREE_DISPLAY_NAME : treeId;
			setString(tree.name(), displayName);
		}
	}

	private TreeContext getContextOrThrow(String treeId) {
		final String resolved = (treeId == null || treeId.isEmpty()) ? getDefaultTreeId() : treeId;
		if (resolved == null) {
			throw new TreeNotFoundException("Kein Stammbaum vorhanden");
		}
		synchronized (registryLock) {
			final TreeContext context = trees.get(resolved);
			if (context == null) {
				throw new TreeNotFoundException("Stammbaum nicht gefunden: " + resolved);
			}
			return context;
		}
	}

	private String getDefaultTreeIdInternal() {
		if (trees.containsKey(DEFAULT_TREE_RESOURCE_NAME)) {
			return DEFAULT_TREE_RESOURCE_NAME;
		}
		return trees.isEmpty() ? null : trees.keySet().iterator().next();
	}

	private String generateTreeResourceName() {
		for (int i = 0; i < 100; i++) {
			final String candidate = "familyTree_" + UUID.randomUUID().toString().replace("-", "");
			if (!trees.containsKey(candidate)
					&& appMan.getResourceAccess().getResource("/" + candidate) == null) {
				return candidate;
			}
		}
		throw new IllegalStateException("Konnte keinen eindeutigen Ressourcennamen für den Stammbaum erzeugen");
	}

	private void ensureBaseDirectory() {
		if (imageBaseDirectory.exists()) {
			if (!imageBaseDirectory.isDirectory()) {
				logger.warn("Family tree image base path {} is not a directory",
						imageBaseDirectory.getAbsolutePath());
			}
			return;
		}
		if (!imageBaseDirectory.mkdirs() && !imageBaseDirectory.isDirectory()) {
			logger.warn("Could not create family tree image base directory {}",
					imageBaseDirectory.getAbsolutePath());
		}
	}

	private void migrateLegacyImages() {
		if (!imageBaseDirectory.isDirectory()) {
			return;
		}
		final String defaultTreeId = getDefaultTreeIdInternal();
		if (defaultTreeId == null) {
			return;
		}
		final File[] files = imageBaseDirectory.listFiles();
		if (files == null) {
			return;
		}
		final File targetDir = new File(imageBaseDirectory, defaultTreeId);
		for (File file : files) {
			if (!file.isFile() || !FamilyTreeImageStore.isSupportedFileName(file.getName())) {
				continue;
			}
			if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.isDirectory()) {
				logger.warn("Could not create family tree image directory {}", targetDir.getAbsolutePath());
				return;
			}
			final File target = uniqueTarget(targetDir, file.getName());
			if (file.renameTo(target)) {
				logger.info("Migrated legacy family tree image {} to {}", file.getName(),
						target.getAbsolutePath());
			}
			else {
				logger.warn("Could not migrate legacy family tree image {}", file.getAbsolutePath());
			}
		}
	}

	private static File uniqueTarget(File directory, String fileName) {
		File candidate = new File(directory, fileName);
		if (!candidate.exists()) {
			return candidate;
		}
		final int dot = fileName.lastIndexOf('.');
		final String base = dot > 0 ? fileName.substring(0, dot) : fileName;
		final String extension = dot > 0 ? fileName.substring(dot) : "";
		for (int i = 1; i < 10000; i++) {
			candidate = new File(directory, base + "-" + i + extension);
			if (!candidate.exists()) {
				return candidate;
			}
		}
		return new File(directory, base + "-" + System.currentTimeMillis() + extension);
	}

	private void notifyUpdate(String treeId, String event, String entityId, String message) {
		final TreeUpdateListener listener = updateListener;
		if (listener == null) {
			return;
		}
		try {
			listener.onTreeChanged(treeId, event, entityId, message);
		} catch (RuntimeException e) {
			if (logger != null) {
				logger.warn("Family tree update listener failed for '{}': {}", treeId, e.getMessage());
			}
		}
	}

	private static void setString(StringResource resource, String value) {
		final StringResource target = resource.exists() ? resource : (StringResource) resource.create();
		target.setValue(value != null ? value : "");
		if (!target.isActive()) {
			target.activate(false);
		}
	}

	private static String safeValue(String value) {
		return value != null ? value.trim() : "";
	}

	private static String optString(JSONObject payload, String key) {
		if (!payload.has(key) || payload.isNull(key)) {
			return "";
		}
		final Object raw = payload.opt(key);
		if (raw == null || raw == JSONObject.NULL) {
			return "";
		}
		return String.valueOf(raw).trim();
	}

	private static final class TreeContext {
		final FamilyTree tree;
		final FamilyTreeService service;
		final FamilyTreeImageStore imageStore;

		TreeContext(FamilyTree tree, FamilyTreeService service, FamilyTreeImageStore imageStore) {
			this.tree = tree;
			this.service = service;
			this.imageStore = imageStore;
		}
	}
}
