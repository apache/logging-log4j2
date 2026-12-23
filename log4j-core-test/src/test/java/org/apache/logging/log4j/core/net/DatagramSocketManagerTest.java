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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.jupiter.api.Test;

class DatagramSocketManagerTest {

    @Test
    void getContentFormatShouldReportHostNameWhenHostDoesNotResolve() {
        final DatagramSocketManager manager =
                DatagramSocketManager.getSocketManager("loghost.invalid", 1, PatternLayout.createDefaultLayout(), 8192);
        assertThat(manager.getContentFormat()).containsEntry("address", "loghost.invalid");
    }

    @Test
    void getContentFormatShouldReportResolvedAddressForLocalhost() {
        final DatagramSocketManager manager =
                DatagramSocketManager.getSocketManager("localhost", 1, PatternLayout.createDefaultLayout(), 8192);
        assertThat(manager.getContentFormat()).containsEntry("address", "127.0.0.1");
    }

    @Test
    void stopShouldNotSendHeaderOnlyDatagramWhenNoEventWasLogged() throws Exception {
        final InetAddress loopback = InetAddress.getByName("127.0.0.1");
        try (DatagramSocket receiver = new DatagramSocket(0, loopback)) {
            receiver.setSoTimeout(500);
            final int port = receiver.getLocalPort();
            final PatternLayout layout = PatternLayout.newBuilder()
                    .withPattern("%m%n")
                    .setHeader("header%n")
                    .build();
            final DatagramSocketManager manager =
                    DatagramSocketManager.getSocketManager("127.0.0.1", port, layout, 8192);
            manager.close();
            final DatagramPacket packet = new DatagramPacket(new byte[64], 64);
            assertThrows(SocketTimeoutException.class, () -> receiver.receive(packet));
        }
    }
}
