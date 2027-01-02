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

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.json.JSONException;
import org.json.JSONObject;
import org.ogema.core.logging.OgemaLogger;

/**
 * Embedded WebSocket server that pushes family tree updates to the live view.
 * <p>
 * Clients subscribe to a tree either via the {@code treeId} query parameter on
 * the WebSocket URL ({@code ws://host:8181/familytree?treeId=<id>}) or by
 * sending a {@code {"type":"subscribe","treeId":"<id>"}} message. Updates are
 * only broadcast to clients subscribed to the affected tree.
 */
public class FamilyTreeWebSocketServer extends WebSocketServer {

	private final FamilyTreeManager manager;
	private final OgemaLogger logger;
	private final int port;
	private final Map<String, Set<WebSocket>> treeSubscribers =
			new ConcurrentHashMap<String, Set<WebSocket>>();
	private final Map<WebSocket, String> connectionTrees = new ConcurrentHashMap<WebSocket, String>();

	public FamilyTreeWebSocketServer(int port, FamilyTreeManager manager, OgemaLogger logger) {
		super(new InetSocketAddress(port));
		this.port = port;
		this.manager = manager;
		this.logger = logger;
	}

	@Override
	public void onOpen(WebSocket conn, ClientHandshake handshake) {
		logger.debug("Family tree WebSocket client connected: {}", conn.getRemoteSocketAddress());
		final String requestedTreeId = extractTreeId(handshake != null ? handshake.getResourceDescriptor() : null);
		final String treeId = requestedTreeId != null ? requestedTreeId : manager.getDefaultTreeId();
		if (treeId == null) {
			sendErrorAndClose(conn, "Kein Stammbaum vorhanden");
			return;
		}
		try {
			subscribe(conn, treeId);
		} catch (FamilyTreeManager.TreeNotFoundException e) {
			sendErrorAndClose(conn, e.getMessage());
		}
	}

	@Override
	public void onClose(WebSocket conn, int code, String reason, boolean remote) {
		final String treeId = connectionTrees.remove(conn);
		if (treeId != null) {
			removeSubscriber(treeId, conn);
		}
		logger.debug("Family tree WebSocket client disconnected: {} (code={}, reason={}, remote={})",
				conn.getRemoteSocketAddress(), code, reason, remote);
	}

	@Override
	public void onMessage(WebSocket conn, String message) {
		if (message == null) {
			return;
		}
		JSONObject payload = null;
		final String trimmed = message.trim();
		if (trimmed.startsWith("{")) {
			try {
				payload = new JSONObject(trimmed);
			} catch (JSONException e) {
				payload = null;
			}
		}
		final String type = payload != null ? payload.optString("type", "") : "";
		final String requestedTreeId = payload != null ? optString(payload, "treeId") : null;
		if ("subscribe".equals(type) || "refresh".equals(type) || message.contains("refresh")
				|| message.contains("subscribe")) {
			try {
				final String treeId;
				if (requestedTreeId != null && !requestedTreeId.isEmpty()) {
					treeId = requestedTreeId;
				}
				else {
					final String current = connectionTrees.get(conn);
					treeId = current != null ? current : manager.getDefaultTreeId();
				}
				if (treeId == null) {
					sendError(conn, "Kein Stammbaum vorhanden");
					return;
				}
				final String current = connectionTrees.get(conn);
				if ("subscribe".equals(type) || (requestedTreeId != null && !requestedTreeId.equals(current))) {
					subscribe(conn, treeId);
				}
				else {
					conn.send(manager.getService(treeId).buildMessage("initial", null));
				}
			} catch (FamilyTreeManager.TreeNotFoundException e) {
				sendError(conn, e.getMessage());
			} catch (RuntimeException e) {
				logger.warn("Family tree WebSocket message handling failed: {}", e.getMessage());
			}
		}
	}

	@Override
	public void onError(WebSocket conn, Exception ex) {
		if (conn != null) {
			logger.warn("Family tree WebSocket error for client {}: {}",
					conn.getRemoteSocketAddress(), ex.getMessage());
			logger.debug("WebSocket client error details", ex);
		}
		else {
			logger.error("Family tree WebSocket server error on port {}: {}", port, ex.getMessage());
			logger.debug("WebSocket server error details", ex);
		}
	}

	@Override
	public void onStart() {
		logger.info("Family tree WebSocket server started on port {}", port);
	}

	public void broadcastTree(String treeId, String message) {
		if (treeId == null || message == null) {
			return;
		}
		final Set<WebSocket> subscribers = treeSubscribers.get(treeId);
		if (subscribers == null) {
			return;
		}
		for (WebSocket conn : new ArrayList<WebSocket>(subscribers)) {
			if (!conn.isOpen()) {
				removeSubscriber(treeId, conn);
				connectionTrees.remove(conn);
				continue;
			}
			try {
				conn.send(message);
			} catch (RuntimeException e) {
				logger.warn("Could not send family tree update to {}: {}",
						conn.getRemoteSocketAddress(), e.getMessage());
				removeSubscriber(treeId, conn);
				connectionTrees.remove(conn);
			}
		}
	}

	public void closeTree(String treeId) {
		if (treeId == null) {
			return;
		}
		final Set<WebSocket> subscribers = treeSubscribers.remove(treeId);
		if (subscribers == null) {
			return;
		}
		for (WebSocket conn : new ArrayList<WebSocket>(subscribers)) {
			connectionTrees.remove(conn);
			try {
				conn.close(1000, "Stammbaum gelöscht");
			} catch (RuntimeException e) {
				logger.warn("Could not close family tree WebSocket connection {}: {}",
						conn.getRemoteSocketAddress(), e.getMessage());
			}
		}
	}

	private void subscribe(WebSocket conn, String treeId) {
		final FamilyTreeService service = manager.getService(treeId);
		final String previous = connectionTrees.put(conn, treeId);
		if (previous != null && !previous.equals(treeId)) {
			removeSubscriber(previous, conn);
		}
		subscribersFor(treeId).add(conn);
		conn.send(service.buildMessage("initial", null));
	}

	private Set<WebSocket> subscribersFor(String treeId) {
		Set<WebSocket> set = treeSubscribers.get(treeId);
		if (set == null) {
			set = Collections.newSetFromMap(new ConcurrentHashMap<WebSocket, Boolean>());
			final Set<WebSocket> existing = treeSubscribers.putIfAbsent(treeId, set);
			if (existing != null) {
				set = existing;
			}
		}
		return set;
	}

	private void removeSubscriber(String treeId, WebSocket conn) {
		final Set<WebSocket> set = treeSubscribers.get(treeId);
		if (set != null) {
			set.remove(conn);
		}
	}

	private void sendError(WebSocket conn, String message) {
		final JSONObject error = new JSONObject();
		error.put("type", "error");
		error.put("error", message != null ? message : "Unbekannter Fehler");
		try {
			conn.send(error.toString());
		} catch (RuntimeException e) {
			logger.warn("Could not send family tree WebSocket error: {}", e.getMessage());
		}
	}

	private void sendErrorAndClose(WebSocket conn, String message) {
		sendError(conn, message);
		try {
			conn.close(1008, message != null ? message : "Fehler");
		} catch (RuntimeException e) {
			logger.warn("Could not close family tree WebSocket connection: {}", e.getMessage());
		}
	}

	private static String extractTreeId(String resourceDescriptor) {
		if (resourceDescriptor == null) {
			return null;
		}
		final int questionMark = resourceDescriptor.indexOf('?');
		if (questionMark < 0 || questionMark == resourceDescriptor.length() - 1) {
			return null;
		}
		final String query = resourceDescriptor.substring(questionMark + 1);
		final String[] pairs = query.split("&");
		for (String pair : pairs) {
			final int equals = pair.indexOf('=');
			final String key = equals >= 0 ? pair.substring(0, equals) : pair;
			if (!"treeId".equals(key)) {
				continue;
			}
			final String value = equals >= 0 ? pair.substring(equals + 1) : "";
			try {
				return URLDecoder.decode(value, "UTF-8");
			} catch (Exception e) {
				return value;
			}
		}
		return null;
	}

	private static String optString(JSONObject payload, String key) {
		if (!payload.has(key) || payload.isNull(key)) {
			return null;
		}
		final Object raw = payload.opt(key);
		if (raw == null || raw == JSONObject.NULL) {
			return null;
		}
		return String.valueOf(raw).trim();
	}
}
