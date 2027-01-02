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

import org.apache.felix.scr.annotations.Component;
import org.apache.felix.scr.annotations.Service;
import org.ogema.core.application.Application;
import org.ogema.core.application.ApplicationManager;
import org.ogema.core.logging.OgemaLogger;
import org.ogema.core.security.WebAccessManager;
import org.ogema.model.familytree.FamilyTree;

/**
 * OGEMA application providing an HTTP input view and a WebSocket-based live
 * view for a family tree.
 */
@Component(specVersion = "1.2", immediate = true)
@Service(Application.class)
public class FamilyTreeApp implements Application {

	private static final int DEFAULT_WEBSOCKET_PORT = 8181;
	private static final String WEBSOCKET_PORT_PROPERTY = "org.ogema.apps.familytree.websocket.port";
	private static final String WEB_RESOURCE_PACKAGE = "org/ogema/apps/familytree/web";
	private static final String TREE_RESOURCE_NAME = "familyTree";

	private ApplicationManager appMan;
	private OgemaLogger logger;
	private FamilyTreeService service;
	private FamilyTreeImageStore imageStore;
	private FamilyTreeWebSocketServer webSocketServer;

	@Override
	public void start(ApplicationManager appManager) {
		this.appMan = appManager;
		this.logger = appManager.getLogger();

		final int webSocketPort = readWebSocketPort();
		final FamilyTree tree = getOrCreateTree(appManager);
		this.imageStore = new FamilyTreeImageStore(resolveImageDirectory(), logger);
		this.service = new FamilyTreeService(tree, imageStore, logger, webSocketPort);
		this.webSocketServer = new FamilyTreeWebSocketServer(webSocketPort, service, logger);
		this.service.setUpdateListener(new FamilyTreeService.TreeUpdateListener() {
			@Override
			public void onTreeChanged(String event, String entityId, String message) {
				final FamilyTreeWebSocketServer server = webSocketServer;
				if (server != null) {
					server.broadcastTree(message);
				}
			}
		});

		try {
			webSocketServer.start();
		} catch (RuntimeException e) {
			logger.error("Failed to start family tree WebSocket server on port {}", webSocketPort, e);
			webSocketServer = null;
		}

		final WebAccessManager webAccess = appManager.getWebAccessManager();
		webAccess.registerWebResourcePath("/", WEB_RESOURCE_PACKAGE);
		webAccess.registerWebResourcePath("/api", new FamilyTreeApiServlet(service, imageStore, logger));
		logger.info("FamilyTreeApp started (tree resource '{}', WebSocket port {}, image directory '{}')",
				tree.getPath(), webSocketPort, imageStore.getDirectory().getAbsolutePath());
	}

	@Override
	public void stop(AppStopReason reason) {
		if (appMan != null) {
			final WebAccessManager webAccess = appMan.getWebAccessManager();
			try {
				webAccess.unregisterWebResourcePath("/api");
			} catch (RuntimeException e) {
				if (logger != null) {
					logger.warn("Could not unregister family tree API servlet: {}", e.getMessage());
				}
			}
			try {
				webAccess.unregisterWebResourcePath("/");
			} catch (RuntimeException e) {
				if (logger != null) {
					logger.warn("Could not unregister family tree web resources: {}", e.getMessage());
				}
			}
		}
		if (webSocketServer != null) {
			try {
				webSocketServer.stop(1000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (RuntimeException e) {
				if (logger != null) {
					logger.warn("Error while stopping family tree WebSocket server: {}", e.getMessage());
				}
			}
			webSocketServer = null;
		}
		if (service != null) {
			service.setUpdateListener(null);
			service = null;
		}
		imageStore = null;
		appMan = null;
		logger = null;
	}

	private FamilyTree getOrCreateTree(ApplicationManager appManager) {
		final List<FamilyTree> trees = appManager.getResourceAccess().getToplevelResources(FamilyTree.class);
		if (trees.isEmpty()) {
			final FamilyTree created = appManager.getResourceManagement().createResource(TREE_RESOURCE_NAME,
					FamilyTree.class);
			logger.info("Created family tree resource '{}'", created.getPath());
			return created;
		}
		final FamilyTree tree = trees.get(0);
		logger.info("Using existing family tree resource '{}'", tree.getPath());
		return tree;
	}

	private File resolveImageDirectory() {
		try {
			final String configured = System.getProperty(FamilyTreeImageStore.DIRECTORY_PROPERTY);
			if (configured != null && !configured.trim().isEmpty()) {
				return new File(configured.trim());
			}
		} catch (SecurityException e) {
			logger.warn("No permission to read {}, using {}", FamilyTreeImageStore.DIRECTORY_PROPERTY,
					FamilyTreeImageStore.DEFAULT_DIRECTORY);
		}
		return new File(FamilyTreeImageStore.DEFAULT_DIRECTORY);
	}

	private int readWebSocketPort() {
		try {
			final String value = System.getProperty(WEBSOCKET_PORT_PROPERTY);
			if (value != null && !value.trim().isEmpty()) {
				final int port = Integer.parseInt(value.trim());
				if (port > 0 && port < 65536) {
					return port;
				}
				logger.warn("Invalid WebSocket port '{}' in {}, using {}", value, WEBSOCKET_PORT_PROPERTY,
						DEFAULT_WEBSOCKET_PORT);
			}
		} catch (SecurityException e) {
			logger.warn("No permission to read {}, using {}", WEBSOCKET_PORT_PROPERTY, DEFAULT_WEBSOCKET_PORT);
		} catch (NumberFormatException e) {
			logger.warn("Invalid WebSocket port in {}, using {}", WEBSOCKET_PORT_PROPERTY, DEFAULT_WEBSOCKET_PORT);
		}
		return DEFAULT_WEBSOCKET_PORT;
	}
}
