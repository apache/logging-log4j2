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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.datastax.driver.core.BatchStatement;
import com.datastax.driver.core.Cluster;
import com.datastax.driver.core.EndPoint;
import com.datastax.driver.core.JdkSSLOptions;
import com.datastax.driver.core.RemoteEndpointAwareJdkSSLOptions;
import com.datastax.driver.core.SSLOptions;
import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.db.ColumnMapping;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.core.config.xml.XmlConfiguration;
import org.apache.logging.log4j.core.net.SocketAddress;
import org.apache.logging.log4j.core.net.ssl.SslConfiguration;
import org.apache.logging.log4j.core.util.ReflectionUtil;
import org.apache.logging.log4j.test.TestProperties;
import org.apache.logging.log4j.test.junit.UsingTestProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CassandraManagerSslTest {

    @Test
    void sslOptionsEnableHttpsEndpointIdentificationWhenVerifyHostNameIsTrue() {
        final SslConfiguration sslConfiguration = SslConfiguration.createSSLConfiguration(null, null, null, true);
        final RemoteEndpointAwareJdkSSLOptions options = CassandraManager.createSSLOptions(sslConfiguration);

        assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, options);
        assertSame(sslConfiguration.getSslContext(), extractSslContext(options));
        assertEquals(
                "HTTPS",
                options.newSSLHandler(null, (EndPoint) () -> InetSocketAddress.createUnresolved("example.com", 9042))
                        .engine()
                        .getSSLParameters()
                        .getEndpointIdentificationAlgorithm());
    }

    @Test
    void sslOptionsSkipEndpointIdentificationWhenVerifyHostNameIsFalse() {
        final SslConfiguration sslConfiguration = SslConfiguration.createSSLConfiguration(null, null, null, false);
        final RemoteEndpointAwareJdkSSLOptions options = CassandraManager.createSSLOptions(sslConfiguration);

        assertFalse(options instanceof CassandraManager.HostNameVerifyingSSLOptions);
        assertSame(sslConfiguration.getSslContext(), extractSslContext(options));
        assertNull(options.newSSLHandler(null, (EndPoint) () -> InetSocketAddress.createUnresolved("example.com", 9042))
                .engine()
                .getSSLParameters()
                .getEndpointIdentificationAlgorithm());
    }

    @Test
    void managerUsesExplicitSslConfigurationWhenProvided() throws Exception {
        final SslConfiguration sslConfiguration = SslConfiguration.createSSLConfiguration(null, null, null, true);
        final SSLOptions sslOptions = sslOptionsOfNewManager(true, sslConfiguration);

        assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, sslOptions);
        assertSame(sslConfiguration.getSslContext(), extractSslContext(sslOptions));
    }

    @Test
    @UsingTestProperties
    void managerUsesGlobalSslConfigurationFactoryWhenPropertiesConfigured(
            @TempDir final Path tempDir, final TestProperties props) throws Exception {
        final Path trustStore = createEmptyPkcs12Store(tempDir.resolve("truststore.p12"), "changeit");
        props.setProperty("log4j2.trustStoreLocation", trustStore.toString());
        props.setProperty("log4j2.trustStorePassword", "changeit");
        props.setProperty("log4j2.trustStoreKeyStoreType", "PKCS12");
        props.setProperty("log4j2.sslVerifyHostName", true);

        final SSLOptions verifyingOptions = sslOptionsOfNewManager(true, null);
        assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, verifyingOptions);
        assertNotSame(SSLContext.getDefault(), extractSslContext(verifyingOptions));

        props.setProperty("log4j2.sslVerifyHostName", false);
        final SSLOptions nonVerifyingOptions = sslOptionsOfNewManager(true, null);
        assertInstanceOf(RemoteEndpointAwareJdkSSLOptions.class, nonVerifyingOptions);
        assertFalse(nonVerifyingOptions instanceof CassandraManager.HostNameVerifyingSSLOptions);
        assertNotSame(SSLContext.getDefault(), extractSslContext(nonVerifyingOptions));
    }

    @Test
    @UsingTestProperties
    void managerKeepsDriverDefaultsWhenNoSslConfigurationPresent() throws Exception {
        final SSLOptions sslOptions = sslOptionsOfNewManager(true, null);
        assertInstanceOf(RemoteEndpointAwareJdkSSLOptions.class, sslOptions);
        assertFalse(sslOptions instanceof CassandraManager.HostNameVerifyingSSLOptions);
    }

    @Test
    void managerDisablesTlsWhenUseTlsIsFalse() throws Exception {
        final SslConfiguration sslConfiguration = SslConfiguration.createSSLConfiguration(null, null, null, true);
        assertNull(sslOptionsOfNewManager(false, sslConfiguration));
    }

    @Test
    void appenderBuilderPassesSslConfigurationToManager() throws Exception {
        final SslConfiguration sslConfiguration = SslConfiguration.createSSLConfiguration(null, null, null, true);
        final CassandraAppender appender = CassandraAppender.newBuilder()
                .setName("CassandraAppenderSslTest-" + System.nanoTime())
                .setContactPoints(SocketAddress.getLoopback())
                .setColumns(new ColumnMapping[0])
                .setUseTls(true)
                .setSslConfiguration(sslConfiguration)
                .setClusterName("test")
                .setKeyspace("keyspace")
                .setTable("table")
                .build();
        try {
            final SSLOptions sslOptions = sslOptionsOf(appender.getManager());
            assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, sslOptions);
            assertSame(sslConfiguration.getSslContext(), extractSslContext(sslOptions));
        } finally {
            appender.getManager().stop(0, TimeUnit.MILLISECONDS);
        }
    }

    @Test
    @UsingTestProperties
    void xmlConfigurationBindsNestedSslElement() throws Exception {
        final SSLOptions verifyingOptions = sslOptionsFromXml(true);
        assertInstanceOf(CassandraManager.HostNameVerifyingSSLOptions.class, verifyingOptions);
        assertEquals(
                "HTTPS",
                ((RemoteEndpointAwareJdkSSLOptions) verifyingOptions)
                        .newSSLHandler(null, (EndPoint) () -> InetSocketAddress.createUnresolved("example.com", 9042))
                        .engine()
                        .getSSLParameters()
                        .getEndpointIdentificationAlgorithm());

        final SSLOptions nonVerifyingOptions = sslOptionsFromXml(false);
        assertInstanceOf(RemoteEndpointAwareJdkSSLOptions.class, nonVerifyingOptions);
        assertFalse(nonVerifyingOptions instanceof CassandraManager.HostNameVerifyingSSLOptions);
        assertNull(((RemoteEndpointAwareJdkSSLOptions) nonVerifyingOptions)
                .newSSLHandler(null, (EndPoint) () -> InetSocketAddress.createUnresolved("example.com", 9042))
                .engine()
                .getSSLParameters()
                .getEndpointIdentificationAlgorithm());
    }

    private static SSLOptions sslOptionsFromXml(final boolean verifyHostName) throws Exception {
        final String appenderName = "CassandraXmlSsl-" + System.nanoTime();
        final String xml = "<Configuration status=\"OFF\">"
                + "<Appenders>"
                + "<Cassandra name=\"" + appenderName
                + "\" clusterName=\"test\" keyspace=\"ks\" table=\"tbl\" useTls=\"true\">"
                + "<SocketAddress host=\"127.0.0.1\" port=\"9042\"/>"
                + "<ColumnMapping name=\"msg\" pattern=\"%m\"/>"
                + "<Ssl verifyHostName=\"" + verifyHostName + "\"/>"
                + "</Cassandra>"
                + "</Appenders>"
                + "<Loggers><Root level=\"INFO\"/></Loggers>"
                + "</Configuration>";
        final ConfigurationSource source =
                new ConfigurationSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        final XmlConfiguration config = new XmlConfiguration(new LoggerContext("test"), source);
        config.initialize();
        final CassandraAppender appender = config.getAppender(appenderName);
        try {
            return sslOptionsOf(appender.getManager());
        } finally {
            appender.getManager().stop(0, TimeUnit.MILLISECONDS);
        }
    }

    private static SSLOptions sslOptionsOf(final CassandraManager manager) throws Exception {
        final Cluster cluster =
                (Cluster) ReflectionUtil.getFieldValue(CassandraManager.class.getDeclaredField("cluster"), manager);
        return cluster.getConfiguration().getProtocolOptions().getSSLOptions();
    }

    @SuppressWarnings("deprecation")
    private static SSLContext extractSslContext(final SSLOptions sslOptions) {
        try {
            return (SSLContext)
                    ReflectionUtil.getFieldValue(JdkSSLOptions.class.getDeclaredField("context"), sslOptions);
        } catch (final NoSuchFieldException e) {
            throw new AssertionError(e);
        }
    }

    private static Path createEmptyPkcs12Store(final Path path, final String password) throws Exception {
        final KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, password.toCharArray());
        try (final OutputStream out = Files.newOutputStream(path)) {
            keyStore.store(out, password.toCharArray());
        }
        return path;
    }

    private static SSLOptions sslOptionsOfNewManager(final boolean useTls, final SslConfiguration sslConfiguration)
            throws Exception {
        final CassandraManager manager = CassandraManager.getManager(
                "CassandraManagerSslTest-" + System.nanoTime(),
                new SocketAddress[] {SocketAddress.getLoopback()},
                new ColumnMapping[0],
                useTls,
                "test",
                "keyspace",
                "table",
                null,
                null,
                false,
                0,
                false,
                BatchStatement.Type.LOGGED,
                sslConfiguration);
        try {
            return sslOptionsOf(manager);
        } finally {
            manager.stop(0, TimeUnit.MILLISECONDS);
        }
    }
}
