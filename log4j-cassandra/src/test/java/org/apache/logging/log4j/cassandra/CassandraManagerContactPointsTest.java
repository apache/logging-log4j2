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
package org.apache.logging.log4j.cassandra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import org.apache.logging.log4j.core.net.SocketAddress;
import org.junit.jupiter.api.Test;

class CassandraManagerContactPointsTest {

    @Test
    void unresolvedContactPointKeepsHostAndGetsDefaultPort() {
        final InetSocketAddress[] contactPoints = CassandraManager.convertAndAddDefaultPorts(
                SocketAddress.newBuilder().setHost("cassandra.invalid").build());
        assertEquals(1, contactPoints.length);
        assertTrue(contactPoints[0].isUnresolved());
        assertEquals("cassandra.invalid", contactPoints[0].getHostString());
        assertEquals(9042, contactPoints[0].getPort());
    }

    @Test
    void resolvedContactPointGetsDefaultPort() {
        final InetSocketAddress[] contactPoints = CassandraManager.convertAndAddDefaultPorts(
                SocketAddress.newBuilder().setHost("127.0.0.1").build());
        assertFalse(contactPoints[0].isUnresolved());
        assertEquals(InetAddress.getLoopbackAddress(), contactPoints[0].getAddress());
        assertEquals(9042, contactPoints[0].getPort());
    }

    @Test
    void explicitPortIsKept() {
        final InetSocketAddress[] contactPoints = CassandraManager.convertAndAddDefaultPorts(SocketAddress.newBuilder()
                .setHost("cassandra.invalid")
                .setPort(9142)
                .build());
        assertEquals("cassandra.invalid", contactPoints[0].getHostString());
        assertEquals(9142, contactPoints[0].getPort());
    }
}
