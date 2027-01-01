/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to you under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.logging.log4j.core.net;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.apache.logging.log4j.core.util.NullOutputStream;
import org.junit.jupiter.api.Test;

class TcpSocketManagerTest {

    @Test
    void getContentFormatShouldReportResolvedAddressForLocalhost() {
        final TcpSocketManager manager = TcpSocketManager.getSocketManager(
                "localhost",
                1,
                1000,
                TcpSocketManager.DEFAULT_RECONNECTION_DELAY_MILLIS,
                false,
                PatternLayout.createDefaultLayout(),
                8192,
                null);
        assertThat(manager.getContentFormat()).containsEntry("address", "127.0.0.1");
    }

    @Test
    void closeShouldNotLeaveOpenTheSocketOfAPendingReconnection() throws Exception {
        final CompletableFuture<Thread> connecting = new CompletableFuture<>();
        final CompletableFuture<Socket> connected = new CompletableFuture<>();
        final Semaphore managerClosed = new Semaphore(0);
        final InetAddress loopback = InetAddress.getLoopbackAddress();
        try (final ServerSocket server = new ServerSocket(0, 1, loopback)) {
            // Without an initial socket, the constructor starts the reconnector thread
            final TcpSocketManager manager =
                    new TcpSocketManager(
                            "TCP:close-during-reconnect",
                            NullOutputStream.getInstance(),
                            null,
                            loopback,
                            loopback.getHostAddress(),
                            server.getLocalPort(),
                            0,
                            1,
                            true,
                            PatternLayout.createDefaultLayout(),
                            8192,
                            null) {
                        @Override
                        protected Socket createSocket(final InetSocketAddress socketAddress) throws IOException {
                            connecting.complete(Thread.currentThread());
                            // Like `Socket.connect()`, this does not respond to interrupts
                            managerClosed.acquireUninterruptibly();
                            final Socket socket = super.createSocket(socketAddress);
                            connected.complete(socket);
                            return socket;
                        }
                    };
            final Thread reconnector;
            try {
                reconnector = connecting.get(10, TimeUnit.SECONDS);
                manager.close();
            } finally {
                managerClosed.release();
            }
            reconnector.join(TimeUnit.SECONDS.toMillis(10));
            assertThat(reconnector.isAlive()).isFalse();

            try (final Socket socket = connected.get(10, TimeUnit.SECONDS)) {
                assertThat(socket.isClosed())
                        .as("socket connected after close is closed")
                        .isTrue();
                assertThat(manager.getSocket()).isNull();
            }
        }
    }
}
