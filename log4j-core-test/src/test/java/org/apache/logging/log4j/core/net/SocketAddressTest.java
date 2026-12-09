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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import org.apache.logging.log4j.core.config.Node;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.apache.logging.log4j.core.config.plugins.util.PluginBuilder;
import org.apache.logging.log4j.core.config.plugins.util.PluginManager;
import org.apache.logging.log4j.core.config.plugins.util.PluginType;
import org.apache.logging.log4j.test.junit.StatusLoggerLevel;
import org.junit.jupiter.api.Test;

@StatusLoggerLevel("FATAL")
class SocketAddressTest {

    @Test
    void keepsHostThatDoesNotResolveYet() {
        final SocketAddress socketAddress = buildPlugin("loghost.invalid", "9042");
        assertNotNull(socketAddress, "a host that is not in DNS yet must be accepted");
        assertTrue(socketAddress.getSocketAddress().isUnresolved());
        assertEquals("loghost.invalid", socketAddress.getHostName());
        assertEquals(9042, socketAddress.getPort());
    }

    @Test
    void resolvesHostThatIsInDns() {
        final SocketAddress socketAddress = buildPlugin("127.0.0.1", "9042");
        assertNotNull(socketAddress);
        assertFalse(socketAddress.getSocketAddress().isUnresolved());
        assertEquals(InetAddress.getLoopbackAddress(), socketAddress.getAddress());
    }

    @Test
    void builderAcceptsInetAddress() {
        final SocketAddress socketAddress = SocketAddress.newBuilder()
                .setHost(InetAddress.getLoopbackAddress())
                .setPort(9042)
                .build();
        assertEquals(InetAddress.getLoopbackAddress(), socketAddress.getAddress());
        assertEquals(9042, socketAddress.getPort());
    }

    @SuppressWarnings("unchecked")
    private static SocketAddress buildPlugin(final String host, final String port) {
        final PluginManager manager = new PluginManager(Node.CATEGORY);
        manager.collectPlugins();
        final PluginType<SocketAddress> plugin = (PluginType<SocketAddress>) manager.getPluginType("SocketAddress");
        assertNotNull(plugin);
        final Node node = new Node(null, "SocketAddress", plugin);
        node.getAttributes().put("host", host);
        node.getAttributes().put("port", port);
        return (SocketAddress) new PluginBuilder(plugin)
                .withConfiguration(new NullConfiguration())
                .withConfigurationNode(node)
                .build();
    }
}
