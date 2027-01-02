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

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.ogema.core.logging.OgemaLogger;

/**
 * Embedded WebSocket server that pushes family tree updates to the live view.
 * <p>
 * OGEMA's OSGi HttpService does not provide a container-independent WebSocket
 * registration mechanism, hence the WebSocket endpoint runs on its own port
 * (default 8181, configurable via the system property
 * {@code org.ogema.apps.familytree.websocket.port}).
 */
public class FamilyTreeWebSocketServer extends WebSocketServer {

	private final FamilyTreeService service;
	private final OgemaLogger logger;
	private final int port;

	public FamilyTreeWebSocketServer(int port, FamilyTreeService service, OgemaLogger logger) {
		super(new InetSocketAddress(port));
		this.port = port;
		this.service = service;
		this.logger = logger;
	}

	@Override
	public void onOpen(WebSocket conn, ClientHandshake handshake) {
		logger.debug("Family tree WebSocket client connected: {}", conn.getRemoteSocketAddress());
		conn.send(service.buildMessage("initial", null));
	}

	@Override
	public void onClose(WebSocket conn, int code, String reason, boolean remote) {
		logger.debug("Family tree WebSocket client disconnected: {} (code={}, reason={}, remote={})",
				conn.getRemoteSocketAddress(), code, reason, remote);
	}

	@Override
	public void onMessage(WebSocket conn, String message) {
		if (message != null && message.contains("refresh")) {
			conn.send(service.buildMessage("initial", null));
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

	public void broadcastTree(String message) {
		if (message != null) {
			broadcast(message);
		}
	}
}
