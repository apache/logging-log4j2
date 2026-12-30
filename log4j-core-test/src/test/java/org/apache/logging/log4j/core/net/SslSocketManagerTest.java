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

import static org.apache.logging.log4j.core.net.SslSocketManager.createSniHostName;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import org.apache.logging.log4j.core.Layout;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.apache.logging.log4j.core.net.ssl.KeyStoreConfiguration;
import org.apache.logging.log4j.core.net.ssl.SslConfiguration;
import org.apache.logging.log4j.core.net.ssl.SslKeyStoreConstants;
import org.apache.logging.log4j.core.net.ssl.TrustStoreConfiguration;
import org.apache.logging.log4j.test.junit.UsingStatusListener;
import org.apache.logging.log4j.util.Strings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junitpioneer.jupiter.Issue;

class SslSocketManagerTest {

    private static final String HOST_NAME = "apache.org";

    private static final int HOST_PORT = 443;

    private static final Layout<?> LAYOUT = PatternLayout.createDefaultLayout();

    @Test
    @Issue("https://github.com/apache/logging-log4j2/issues/3947")
    @UsingStatusListener // Suppresses `StatusLogger` output, unless there is a failure
    void should_not_throw_exception_when_configuration_without_KeyStore() throws Exception {
        final TrustStoreConfiguration trustStoreConfig = new TrustStoreConfiguration(
                SslKeyStoreConstants.TRUSTSTORE_LOCATION,
                SslKeyStoreConstants::TRUSTSTORE_PWD,
                SslKeyStoreConstants.TRUSTSTORE_TYPE,
                null);
        final SslConfiguration sslConfig = SslConfiguration.createSSLConfiguration(null, null, trustStoreConfig);
        assertThatCode(() -> {
                    // noinspection EmptyTryBlock
                    try (final SslSocketManager ignored = createSocketManager(sslConfig)) {
                        // Do nothing
                    }
                })
                .doesNotThrowAnyException();
    }

    @Test
    void host_name_verification_should_take_effect() {
        final SslConfiguration sslConfig = SslConfiguration.createSSLConfiguration(
                null,
                null,
                null,
                // Explicitly enable hostname verification
                true);
        try (final SslSocketManager ssm = createSocketManager(sslConfig)) {
            final SSLSocket sslSocket = (SSLSocket) ssm.getSocket();
            final SSLParameters sslParams = sslSocket.getSSLParameters();
            assertThat(sslParams.getEndpointIdentificationAlgorithm()).isEqualTo("HTTPS");
            assertThat(sslParams.getServerNames()).containsOnly(new SNIHostName(HOST_NAME));
        }
    }

    @Test
    @UsingStatusListener // Suppresses `StatusLogger` output, unless there is a failure
    void connect_timeout_should_apply_to_handshake() throws Exception {
        // The server never answers the handshake
        try (final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            final SslSocketManager manager = assertTimeoutPreemptively(
                    Duration.ofSeconds(30), () -> createSocketManager(createSslConfiguration(), server, 200, null));
            try {
                assertThat(manager.getSocket()).isNull();
            } finally {
                manager.close();
            }
            // The client must close the abandoned connection
            try (final Socket client = server.accept()) {
                client.setSoTimeout(30_000);
                final InputStream input = client.getInputStream();
                assertThatCode(() -> {
                            while (input.read() != -1) {
                                // Skip the handshake data
                            }
                        })
                        .doesNotThrowAnyException();
            }
        }
    }

    static Integer[] handshake_should_not_change_socket_timeout() {
        return new Integer[] {null, 100, 40_000};
    }

    @ParameterizedTest
    @MethodSource
    void handshake_should_not_change_socket_timeout(final Integer soTimeoutMillis) throws Exception {
        final SslConfiguration sslConfig = createSslConfiguration();
        try (final ServerSocket server = sslConfig
                .getSslContext()
                .getServerSocketFactory()
                .createServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            final Thread serverThread = new Thread(() -> {
                try (final Socket client = server.accept()) {
                    // Performs the handshake and waits for the client to disconnect
                    client.getInputStream().read();
                } catch (final IOException ignored) {
                    // Do nothing
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();
            final SocketOptions socketOptions = SocketOptions.newBuilder();
            if (soTimeoutMillis != null) {
                socketOptions.setSoTimeout(soTimeoutMillis);
            }
            try (final SslSocketManager manager = createSocketManager(sslConfig, server, 30_000, socketOptions)) {
                assertThat(manager.getSocket()).isNotNull();
                assertThat(manager.getSocket().getSoTimeout()).isEqualTo(soTimeoutMillis != null ? soTimeoutMillis : 0);
            }
        }
    }

    private static SslConfiguration createSslConfiguration() throws Exception {
        final KeyStoreConfiguration keyStoreConfig = new KeyStoreConfiguration(
                SslKeyStoreConstants.KEYSTORE_LOCATION,
                SslKeyStoreConstants::KEYSTORE_PWD,
                SslKeyStoreConstants.KEYSTORE_TYPE,
                null);
        final TrustStoreConfiguration trustStoreConfig = new TrustStoreConfiguration(
                SslKeyStoreConstants.TRUSTSTORE_LOCATION,
                SslKeyStoreConstants::TRUSTSTORE_PWD,
                SslKeyStoreConstants.TRUSTSTORE_TYPE,
                null);
        return SslConfiguration.createSSLConfiguration(null, keyStoreConfig, trustStoreConfig);
    }

    private static SslSocketManager createSocketManager(
            final SslConfiguration sslConfig,
            final ServerSocket server,
            final int connectTimeoutMillis,
            final SocketOptions socketOptions) {
        return SslSocketManager.getSocketManager(
                sslConfig,
                server.getInetAddress().getHostAddress(),
                server.getLocalPort(),
                connectTimeoutMillis,
                60_000,
                true,
                LAYOUT,
                8192,
                socketOptions);
    }

    private static SslSocketManager createSocketManager(final SslConfiguration sslConfig) {
        return SslSocketManager.getSocketManager(
                sslConfig, SslSocketManagerTest.HOST_NAME, HOST_PORT, 0, 0, true, LAYOUT, 8192, null);
    }

    static String[] hostNamesAllowedForSniServerName() {
        return new String[] {
            "apache.org",
            "a.b",
            "sub.domain.co.uk",
            "xn--bcher-kva.example", // valid IDN/punycode
            "my-host-123.example",
            "a1234567890.b1234567890.c1234567890", // numeric/alpha labels
            "EXAMPLE.COM", // case-insensitive
            "service--node.example", // double hyphens allowed
            Strings.repeat("l", 63) + ".com", // 63-char label, valid
            "a.b.c.d.e.f.g.h.i.j", // many labels, short each
        };
    }

    @ParameterizedTest
    @MethodSource("hostNamesAllowedForSniServerName")
    void createSniHostName_should_work_with_allowed_input(String hostName) {
        assertThat(createSniHostName(hostName)).isNotNull();
    }

    static String[] hostNamesNotAllowedForSniServerName() {
        return new String[] {
            // Invalid because IP literals not allowed
            "192.168.1.1", // IPv4 literal
            "2001:db8::1", // IPv6 literal
            "[2001:db8::1]", // IPv6 URL literal form
            // Invalid because illegal characters
            "exa_mple.com", // underscore not allowed
            "host name.com", // space not allowed
            "example!.com", // symbol not allowed
            // Invalid because label syntax violations
            "-example.com", // leading hyphen
            "example-.com", // trailing hyphen
            ".example.com", // leading dot / empty label
            // Invalid because label too long
            Strings.repeat("l", 64) + ".com",
        };
    }

    @ParameterizedTest
    @MethodSource("hostNamesNotAllowedForSniServerName")
    void createSniHostName_should_fail_with_not_allowed_input(String hostName) {
        assertThat(createSniHostName(hostName)).isNull();
    }
}
