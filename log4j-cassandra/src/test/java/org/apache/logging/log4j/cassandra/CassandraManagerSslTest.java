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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.datastax.driver.core.BatchStatement;
import com.datastax.driver.core.Cluster;
import com.datastax.driver.core.JdkSSLOptions;
import com.datastax.driver.core.RemoteEndpointAwareJdkSSLOptions;
import com.datastax.driver.core.SSLOptions;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import org.apache.logging.log4j.core.appender.db.ColumnMapping;
import org.apache.logging.log4j.core.net.SocketAddress;
import org.apache.logging.log4j.core.net.ssl.SslConfiguration;
import org.apache.logging.log4j.core.util.ReflectionUtil;
import org.apache.logging.log4j.test.junit.SetTestProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CassandraManagerSslTest {

    @Test
    void hostNameVerifyingSslOptionsEnableHttpsEndpointIdentification() throws Exception {
        final CassandraManager.HostNameVerifyingSSLOptions options =
                CassandraManager.createHostNameVerifyingSSLOptions();

        assertEquals(
                "HTTPS",
                options.newSSLEngine(null, new InetSocketAddress("example.com", 9042))
                        .getSSLParameters()
                        .getEndpointIdentificationAlgorithm());
    }

    @Test
    @SetTestProperty(key = "log4j2.sslVerifyHostName", value = "true")
    void managerVerifiesHostNameWhenPropertyIsTrue() throws Exception {
        assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, sslOptionsOfNewManager());
    }

    @Test
    @SetTestProperty(key = "log4j2.sslVerifyHostName", value = "false")
    void managerKeepsDriverDefaultsWhenPropertyIsFalse() throws Exception {
        assertFalse(sslOptionsOfNewManager() instanceof CassandraManager.HostNameVerifyingSSLOptions);
    }

    @Test
    void managerKeepsDriverDefaultsWhenPropertyIsUnset() throws Exception {
        assertFalse(sslOptionsOfNewManager() instanceof CassandraManager.HostNameVerifyingSSLOptions);
    }

    @Test
    void managerUsesProvidedSslConfigurationWithHostNameVerification() throws Exception {
        final SslConfiguration sslConfiguration = SslConfiguration.createSSLConfiguration("TLSv1.2", null, null, true);

        final SSLOptions options = sslOptionsOfNewManager(sslConfiguration);

        final CassandraManager.HostNameVerifyingSSLOptions verifyingOptions =
                assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, options);
        assertSame(sslConfiguration.getSslContext(), sslContextOf(options));
        assertEquals(
                "HTTPS",
                verifyingOptions
                        .newSSLEngine(null, new InetSocketAddress("example.com", 9042))
                        .getSSLParameters()
                        .getEndpointIdentificationAlgorithm());
    }

    @Test
    void managerUsesProvidedSslConfigurationWithoutHostNameVerification() throws Exception {
        final SslConfiguration sslConfiguration = SslConfiguration.createSSLConfiguration("TLSv1.2", null, null, false);

        final SSLOptions options = sslOptionsOfNewManager(sslConfiguration);

        assertInstanceOf(RemoteEndpointAwareJdkSSLOptions.class, options);
        // Host name verification (HTTPS endpoint identification) is only enabled by the subclass above.
        assertFalse(options instanceof CassandraManager.HostNameVerifyingSSLOptions);
        assertSame(sslConfiguration.getSslContext(), sslContextOf(options));
    }

    @Test
    void appenderBuilderPassesSslConfigurationToManager() throws Exception {
        final SslConfiguration sslConfiguration = SslConfiguration.createSSLConfiguration(null, null, null, true);
        final CassandraAppender appender = CassandraAppender.newBuilder()
                .setName("CassandraManagerSslTest-" + System.nanoTime())
                .setContactPoints(SocketAddress.getLoopback())
                .setColumns(new ColumnMapping[0])
                .setUseTls(true)
                .setSslConfiguration(sslConfiguration)
                .setClusterName("test")
                .setKeyspace("keyspace")
                .setTable("table")
                .build();
        try {
            final SSLOptions options = sslOptionsOf(appender.getManager());
            assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, options);
            assertSame(sslConfiguration.getSslContext(), sslContextOf(options));
        } finally {
            appender.getManager().stop(0, TimeUnit.MILLISECONDS);
        }
    }

    @Test
    void managerFallsBackToGlobalSslConfigurationProperties(@TempDir final Path tempDir) throws Exception {
        final Path trustStore = tempDir.resolve("truststore.jks");
        final KeyStore keyStore = KeyStore.getInstance("JKS");
        keyStore.load(null, "changeit".toCharArray());
        try (OutputStream outputStream = Files.newOutputStream(trustStore)) {
            keyStore.store(outputStream, "changeit".toCharArray());
        }
        System.setProperty("log4j2.trustStoreLocation", trustStore.toString());
        System.setProperty("log4j2.trustStorePassword", "changeit");
        System.setProperty("log4j2.sslVerifyHostName", "true");
        try {
            final SSLOptions options = sslOptionsOfNewManager();

            assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, options);
            // The context must come from the global trust store configuration, not the JDK default.
            assertNotSame(SSLContext.getDefault(), sslContextOf(options));
        } finally {
            System.clearProperty("log4j2.trustStoreLocation");
            System.clearProperty("log4j2.trustStorePassword");
            System.clearProperty("log4j2.sslVerifyHostName");
        }
    }

    private static SSLOptions sslOptionsOfNewManager() throws Exception {
        return sslOptionsOfNewManager(null);
    }

    private static SSLOptions sslOptionsOfNewManager(final SslConfiguration sslConfiguration) throws Exception {
        final CassandraManager manager = CassandraManager.getManager(
                "CassandraManagerSslTest-" + System.nanoTime(),
                new SocketAddress[] {SocketAddress.getLoopback()},
                new ColumnMapping[0],
                true,
                sslConfiguration,
                "test",
                "keyspace",
                "table",
                null,
                null,
                false,
                0,
                false,
                BatchStatement.Type.LOGGED);
        try {
            return sslOptionsOf(manager);
        } finally {
            manager.stop(0, TimeUnit.MILLISECONDS);
        }
    }

    private static SSLOptions sslOptionsOf(final CassandraManager manager) throws Exception {
        final Cluster cluster =
                (Cluster) ReflectionUtil.getFieldValue(CassandraManager.class.getDeclaredField("cluster"), manager);
        return cluster.getConfiguration().getProtocolOptions().getSSLOptions();
    }

    private static SSLContext sslContextOf(final SSLOptions options) throws Exception {
        return (SSLContext) ReflectionUtil.getFieldValue(JdkSSLOptions.class.getDeclaredField("context"), options);
    }
}
