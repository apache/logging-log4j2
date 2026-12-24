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

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import java.io.IOException;
import java.net.JarURLConnection;
import java.net.ProtocolException;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.test.junit.SetTestProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests which protocols {@link UrlConnectionFactory} uses to access the network.
 */
@WireMockTest
class UrlConnectionFactoryAllowedProtocolsTest {

    @ParameterizedTest
    @CsvSource({
        "http, http://localhost/log4j2.xml",
        "http, jar:http://localhost/config.jar!/log4j2.xml",
        "http, jar:HTTP://localhost/config.jar!/log4j2.xml",
        "ftp, ftp://localhost/log4j2.xml",
        "ftp, jar:ftp://localhost/config.jar!/log4j2.xml"
    })
    void refusesRemoteProtocolsThatAreNotAllowed(final String protocol, final URL url) {
        assertProtocolRefused(protocol, url);
    }

    @Test
    @SetTestProperty(key = "log4j2.configurationAllowedProtocols", value = "jar")
    void refusesRemoteJarFileIfOnlyJarIsAllowed() throws Exception {
        assertProtocolRefused("https", new URL("jar:https://localhost/config.jar!/log4j2.xml"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://localhost/log4j2.xml",
                "jar:https://localhost/config.jar!/log4j2.xml",
                "ftp://localhost/log4j2.xml"
            })
    @SetTestProperty(key = "log4j2.configurationAllowedProtocols", value = "_none")
    void refusesRemoteProtocolsIfNoneIsAllowed(final URL url) {
        assertRefused("No external protocols have been enabled", url);
    }

    /**
     * JREs older than Java 25 use FTP to access {@code file:} URLs with a host name, newer ones throw an exception.
     */
    @Test
    void refusesFtpFallbackOfFileProtocol() throws Exception {
        final URL url = new URL("file://log4j.invalid/log4j2.xml");
        assertThatThrownBy(() -> UrlConnectionFactory.createConnection(url)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> UrlConnectionFactory.createConnection(url, 0, null, null))
                .isInstanceOf(IOException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://localhost/log4j2.xml",
                "jar:https://localhost/config.jar!/log4j2.xml",
                "jar:file:/config.jar!/log4j2.xml"
            })
    void acceptsDefaultProtocols(final URL url) throws Exception {
        assertProtocolAccepted(url);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ftp://localhost/log4j2.xml",
                "jar:ftp://localhost/config.jar!/log4j2.xml",
                "jar:http://localhost/config.jar!/log4j2.xml"
            })
    @SetTestProperty(key = "log4j2.configurationAllowedProtocols", value = "ftp, http, jar")
    void acceptsRemoteProtocolsThatAreAllowed(final URL url) throws Exception {
        assertProtocolAccepted(url);
    }

    /**
     * Class loaders and servlet containers use many local protocols, which users should not need to know.
     */
    @ParameterizedTest
    @ValueSource(strings = {"bundleresource://1.fwk/log4j2.xml", "vfs:/app.war/WEB-INF/classes/log4j2.xml"})
    void acceptsLocalProtocols(final String spec) throws Exception {
        final URLConnection connection = mock(URLConnection.class);
        assertThat(UrlConnectionFactory.createConnection(createUrl(spec, connection)))
                .isSameAs(connection);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Spring Boot executable JAR
                "nested:/app.jar/!BOOT-INF/classes/",
                // JAR in a WAR that Tomcat did not unpack
                "war:file:/app.war*/WEB-INF/lib/config.jar"
            })
    void acceptsLocalJarFiles(final String jarFileUrl) throws Exception {
        final JarURLConnection connection = mock(JarURLConnection.class);
        when(connection.getJarFileURL()).thenReturn(createUrl(jarFileUrl, connection));
        assertProtocolAccepted(createUrl("jar:" + jarFileUrl + "!/log4j2.xml", connection));
    }

    @Test
    void doesNotDownloadRemoteJarFile(final WireMockRuntimeInfo info) throws Exception {
        final URI uri = new URI("jar:" + info.getHttpBaseUrl() + "/config.jar!/log4j2.xml");
        assertThat(ConfigurationSource.fromUri(uri)).isNull();
        info.getWireMock().verifyThat(0, anyRequestedFor(anyUrl()));
    }

    private static void assertProtocolRefused(final String protocol, final URL url) {
        assertRefused("Protocol " + protocol + " has not been enabled as an allowed protocol", url);
    }

    private static void assertRefused(final String message, final URL url) {
        assertThatThrownBy(() -> UrlConnectionFactory.createConnection(url))
                .isInstanceOf(ProtocolException.class)
                .hasMessage(message);
        assertThatThrownBy(() -> UrlConnectionFactory.createConnection(url, 0, null, null))
                .isInstanceOf(ProtocolException.class)
                .hasMessage(message);
    }

    private static void assertProtocolAccepted(final URL url) throws IOException {
        assertThat(UrlConnectionFactory.createConnection(url)).isNotNull();
        final URLConnection connection = UrlConnectionFactory.createConnection(url, 0, null, null);
        assertThat(connection).isNotNull();
    }

    private static URL createUrl(final String spec, final URLConnection connection) throws IOException {
        return new URL(null, spec, new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(final URL url) {
                when(connection.getURL()).thenReturn(url);
                return connection;
            }
        });
    }
}
