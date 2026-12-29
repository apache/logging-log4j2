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
package org.apache.logging.log4j.core.layout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.stream.Stream;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.MarkerManager;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.ConfigurationFactory;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.apache.logging.log4j.core.config.Node;
import org.apache.logging.log4j.core.config.plugins.util.PluginBuilder;
import org.apache.logging.log4j.core.config.plugins.util.PluginManager;
import org.apache.logging.log4j.core.impl.ContextDataFactory;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.net.Facility;
import org.apache.logging.log4j.core.test.BasicConfigurationFactory;
import org.apache.logging.log4j.core.test.appender.ListAppender;
import org.apache.logging.log4j.core.time.MutableInstant;
import org.apache.logging.log4j.core.util.Integers;
import org.apache.logging.log4j.core.util.KeyValuePair;
import org.apache.logging.log4j.message.SimpleMessage;
import org.apache.logging.log4j.message.StructuredDataCollectionMessage;
import org.apache.logging.log4j.message.StructuredDataMessage;
import org.apache.logging.log4j.status.StatusLogger;
import org.apache.logging.log4j.test.junit.UsingAnyThreadContext;
import org.apache.logging.log4j.util.ProcessIdUtil;
import org.apache.logging.log4j.util.StringMap;
import org.apache.logging.log4j.util.Strings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

@UsingAnyThreadContext
class Rfc5424LayoutTest {
    LoggerContext ctx = LoggerContext.getContext();
    Logger root = ctx.getRootLogger();

    private static final String PROCESSID = ProcessIdUtil.getProcessId();
    private static final String line1 =
            String.format("ATM %s - [RequestContext@3692 loginId=\"JohnDoe\"] starting mdc pattern test", PROCESSID);
    private static final String line2 =
            String.format("ATM %s - [RequestContext@3692 loginId=\"JohnDoe\"] empty mdc", PROCESSID);
    private static final String line3 =
            String.format("ATM %s - [RequestContext@3692 loginId=\"JohnDoe\"] filled mdc", PROCESSID);
    private static final String line4 = String.format(
            "ATM %s Audit [Transfer@18060 Amount=\"200.00\" FromAccount=\"123457\" ToAccount=\"123456\"]"
                    + "[RequestContext@3692 ipAddress=\"192.168.0.120\" loginId=\"JohnDoe\"] Transfer Complete",
            PROCESSID);
    private static final String lineEscaped3 = String.format(
            "ATM %s - [RequestContext@3692 escaped=\"Testing escaping #012 \\\" \\] \\\"\" loginId=\"JohnDoe\"] filled"
                    + " mdc",
            PROCESSID);
    private static final String lineEscaped4 = String.format(
            "ATM %s Audit [Transfer@18060 Amount=\"200.00\" FromAccount=\"123457\""
                    + " ToAccount=\"123456\"][RequestContext@3692 escaped=\"Testing escaping #012 \\\" \\] \\\"\""
                    + " ipAddress=\"192.168.0.120\" loginId=\"JohnDoe\"] Transfer Complete",
            PROCESSID);
    private static final String collectionLine1 =
            "[Transfer@18060 Amount=\"200.00\" FromAccount=\"123457\" " + "ToAccount=\"123456\"]";
    private static final String collectionLine2 = "[Extra@18060 Item1=\"Hello\" Item2=\"World\"]";
    private static final String collectionLine3 =
            "[RequestContext@3692 ipAddress=\"192.168.0.120\" loginId=\"JohnDoe\"]";
    private static final String collectionEndOfLine = "Transfer Complete";

    private static final String NEW_LINE_ESCAPE = "\\n";
    private static final String INCLUDED_KEYS = "key1, key2, locale";
    private static final String EXCLUDED_KEYS = "key3, key4";

    static ConfigurationFactory cf = new BasicConfigurationFactory();

    private static PluginManager pluginManager;

    @BeforeAll
    static void setupClass() {
        StatusLogger.getLogger().setLevel(Level.OFF);
        ConfigurationFactory.setConfigurationFactory(cf);
        final LoggerContext ctx = LoggerContext.getContext();
        ctx.reconfigure();

        pluginManager = new PluginManager(Node.CATEGORY);
        pluginManager.collectPlugins();
    }

    @AfterAll
    static void cleanupClass() {
        pluginManager = null;

        ConfigurationFactory.removeConfigurationFactory(cf);
    }

    @Test
    void testTimestampBeforeEpoch() {
        final Rfc5424Layout layout =
                Rfc5424Layout.newBuilder().setAppName("app").build();
        final LogEvent event = Log4jLogEvent.newBuilder()
                .setTimeMillis(-1L)
                .setMessage(new SimpleMessage("m"))
                .build();
        final String expectedTimestamp = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(-1L));
        final String timestamp = layout.toSerializable(event).split(" ")[1];
        assertEquals(expectedTimestamp, timestamp);
    }

    /**
     * Test case for MDC conversion pattern.
     */
    @Test
    void testLayout() {
        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }
        // set up appender
        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                true,
                "RequestContext",
                null,
                null,
                true,
                null,
                "ATM",
                null,
                "key1, key2, locale",
                null,
                "loginId",
                null,
                true,
                null,
                null);
        final ListAppender appender = new ListAppender("List", null, layout, true, false);

        appender.start();

        // set appender on root and set level to debug
        root.addAppender(appender);
        root.setLevel(Level.DEBUG);

        ThreadContext.put("loginId", "JohnDoe");

        // output starting message
        root.debug("starting mdc pattern test");

        root.debug("empty mdc");

        ThreadContext.put("key1", "value1");
        ThreadContext.put("key2", "value2");

        root.debug("filled mdc");

        ThreadContext.put("ipAddress", "192.168.0.120");
        ThreadContext.put("locale", Locale.US.getDisplayName());
        try {
            final StructuredDataMessage msg = new StructuredDataMessage("Transfer@18060", "Transfer Complete", "Audit");
            msg.put("ToAccount", "123456");
            msg.put("FromAccount", "123457");
            msg.put("Amount", "200.00");
            root.info(MarkerManager.getMarker("EVENT"), msg);

            List<String> list = appender.getMessages();

            assertTrue(list.get(0).endsWith(line1), "Expected line 1 to end with: " + line1 + " Actual " + list.get(0));
            assertTrue(list.get(1).endsWith(line2), "Expected line 2 to end with: " + line2 + " Actual " + list.get(1));
            assertTrue(list.get(2).endsWith(line3), "Expected line 3 to end with: " + line3 + " Actual " + list.get(2));
            assertTrue(list.get(3).endsWith(line4), "Expected line 4 to end with: " + line4 + " Actual " + list.get(3));

            for (final String frame : list) {
                int length = -1;
                final int frameLength = frame.length();
                final int firstSpacePosition = frame.indexOf(' ');
                final String messageLength = frame.substring(0, firstSpacePosition);
                try {
                    length = Integers.parseInt(messageLength);
                    // the ListAppender removes the ending newline, so we expect one less size
                    assertEquals(frameLength, messageLength.length() + length);
                } catch (final NumberFormatException e) {
                    fail("Not a valid RFC 5425 frame");
                }
            }

            appender.clear();

            ThreadContext.remove("loginId");

            root.debug("This is a test");

            list = appender.getMessages();
            assertTrue(list.isEmpty(), "No messages expected, found " + list.size());
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    /**
     * Test case for MDC conversion pattern.
     */
    @Test
    void testCollection() {
        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }
        // set up appender
        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                true,
                "RequestContext",
                null,
                null,
                true,
                null,
                "ATM",
                null,
                "key1, key2, locale",
                null,
                "loginId",
                null,
                true,
                null,
                null);
        final ListAppender appender = new ListAppender("List", null, layout, true, false);

        appender.start();

        // set appender on root and set level to debug
        root.addAppender(appender);
        root.setLevel(Level.DEBUG);

        ThreadContext.put("loginId", "JohnDoe");
        ThreadContext.put("ipAddress", "192.168.0.120");
        ThreadContext.put("locale", Locale.US.getDisplayName());
        try {
            final StructuredDataMessage msg = new StructuredDataMessage("Transfer@18060", "Transfer Complete", "Audit");
            msg.put("ToAccount", "123456");
            msg.put("FromAccount", "123457");
            msg.put("Amount", "200.00");
            final StructuredDataMessage msg2 = new StructuredDataMessage("Extra@18060", null, "Audit");
            msg2.put("Item1", "Hello");
            msg2.put("Item2", "World");
            final List<StructuredDataMessage> messages = new ArrayList<>();
            messages.add(msg);
            messages.add(msg2);
            final StructuredDataCollectionMessage collectionMessage = new StructuredDataCollectionMessage(messages);

            root.info(MarkerManager.getMarker("EVENT"), collectionMessage);

            final List<String> list = appender.getMessages();
            final String result = list.get(0);
            assertTrue(
                    result.contains(collectionLine1),
                    "Expected line to contain " + collectionLine1 + ", Actual " + result);
            assertTrue(
                    result.contains(collectionLine2),
                    "Expected line to contain " + collectionLine2 + ", Actual " + result);
            assertTrue(
                    result.contains(collectionLine3),
                    "Expected line to contain " + collectionLine3 + ", Actual " + result);
            assertTrue(
                    result.endsWith(collectionEndOfLine),
                    "Expected line to end with: " + collectionEndOfLine + " Actual " + result);

            for (final String frame : list) {
                int length = -1;
                final int frameLength = frame.length();
                final int firstSpacePosition = frame.indexOf(' ');
                final String messageLength = frame.substring(0, firstSpacePosition);
                try {
                    length = Integers.parseInt(messageLength);
                    // the ListAppender removes the ending newline, so we expect one less size
                    assertEquals(frameLength, messageLength.length() + length);
                } catch (final NumberFormatException e) {
                    fail("Not a valid RFC 5425 frame");
                }
            }

            appender.clear();
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Transfer", "Transfer@32473"})
    void testCollectionMergesElementsWithSameId(final String id) {
        final Rfc5424Layout layout = Rfc5424Layout.newBuilder().build();
        final StructuredDataMessage msg = new StructuredDataMessage(id, "Transfer Complete", "Audit");
        msg.put("Amount", "200.00");
        final StructuredDataMessage msg2 = new StructuredDataMessage(id, null, "Audit");
        msg2.put("ToAccount", "123456");
        final LogEvent event = Log4jLogEvent.newBuilder()
                .setMessage(new StructuredDataCollectionMessage(Arrays.asList(msg, msg2)))
                .build();

        assertThat(layout.toSerializable(event)).contains("[Transfer@32473 Amount=\"200.00\" ToAccount=\"123456\"]");
    }

    @Test
    void testMdcElementMergesStructuredDataWithSameId() {
        final Rfc5424Layout layout = Rfc5424Layout.newBuilder().build();
        final StringMap contextData = ContextDataFactory.createContextData();
        contextData.putValue("loginId", "JohnDoe");
        final StructuredDataMessage msg = new StructuredDataMessage("mdc", "Transfer Complete", "Audit");
        msg.put("Amount", "200.00");
        final LogEvent event = Log4jLogEvent.newBuilder()
                .setMessage(msg)
                .setContextData(contextData)
                .build();

        assertThat(layout.toSerializable(event)).contains("[mdc@32473 Amount=\"200.00\" loginId=\"JohnDoe\"]");
    }

    @ParameterizedTest
    @MethodSource("structuredDataEscapeCases")
    void testMdcNewlineReplacementIsEscaped(final String value, final String replacement, final String expected) {
        final Rfc5424Layout layout =
                Rfc5424Layout.newBuilder().setNewLineEscape(replacement).build();
        final StringMap contextData = ContextDataFactory.createContextData();
        contextData.putValue("k", value);
        final LogEvent event = Log4jLogEvent.newBuilder()
                .setMessage(new SimpleMessage("message"))
                .setContextData(contextData)
                .build();

        assertThat(layout.toSerializable(event)).contains("[mdc@32473 k=\"" + expected + "\"]");
    }

    @ParameterizedTest
    @MethodSource("structuredDataEscapeCases")
    void testStructuredDataNewlineReplacementIsEscaped(
            final String value, final String replacement, final String expected) {
        final Rfc5424Layout layout = Rfc5424Layout.newBuilder()
                .setIncludeMDC(false)
                .setNewLineEscape(replacement)
                .build();
        final StructuredDataMessage message = new StructuredDataMessage("test@32473", "message", "Audit");
        message.put("k", value);
        final LogEvent event = Log4jLogEvent.newBuilder().setMessage(message).build();

        assertThat(layout.toSerializable(event)).contains("[test@32473 k=\"" + expected + "\"]");
    }

    static Stream<Arguments> structuredDataEscapeCases() {
        return Stream.of(
                Arguments.of("A\r\nB", "\\n", "A\\\\nB"),
                Arguments.of("A\nB", "\\n", "A\\\\nB"),
                Arguments.of("A\r\nB", "\"", "A\\\"B"),
                Arguments.of("A\nB", "]", "A\\]B"),
                Arguments.of("A\r\nB", "\"\\]", "A\\\"\\\\\\]B"),
                Arguments.of("A\"\\]\r\nB", "\\n", "A\\\"\\\\\\]\\\\nB"),
                Arguments.of("A\"\\]B", "\\n", "A\\\"\\\\\\]B"),
                Arguments.of("A\r\nB", "#012", "A#012B"),
                Arguments.of("A\r\nB", "", "AB"),
                Arguments.of("A\r\nB", null, "A\r\nB"),
                Arguments.of("A\rB", "\\n", "A\rB"),
                Arguments.of("", "\\n", ""),
                Arguments.of("A\nB\nC", "\\n", "A\\\\nB\\\\nC"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\\n", "\"", "]"})
    void testPlainMessageKeepsNewlineReplacement(final String replacement) {
        final Rfc5424Layout layout =
                Rfc5424Layout.newBuilder().setNewLineEscape(replacement).build();
        final LogEvent event = Log4jLogEvent.newBuilder()
                .setMessage(new SimpleMessage("A\r\nB"))
                .build();

        assertThat(layout.toSerializable(event)).endsWith(" A" + replacement + "B");
    }

    /**
     * Test case for escaping newlines and other SD PARAM-NAME special characters.
     */
    @Test
    void testEscape() {
        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }
        // set up layout/appender
        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                true,
                "RequestContext",
                null,
                null,
                true,
                "#012",
                "ATM",
                null,
                "key1, key2, locale",
                null,
                "loginId",
                null,
                true,
                null,
                null);
        final ListAppender appender = new ListAppender("List", null, layout, true, false);

        appender.start();

        // set appender on root and set level to debug
        root.addAppender(appender);
        root.setLevel(Level.DEBUG);

        ThreadContext.put("loginId", "JohnDoe");

        // output starting message
        root.debug("starting mdc pattern test");

        root.debug("empty mdc");

        ThreadContext.put("escaped", "Testing escaping \n \" ] \"");

        root.debug("filled mdc");

        ThreadContext.put("ipAddress", "192.168.0.120");
        ThreadContext.put("locale", Locale.US.getDisplayName());
        try {
            final StructuredDataMessage msg = new StructuredDataMessage("Transfer@18060", "Transfer Complete", "Audit");
            msg.put("ToAccount", "123456");
            msg.put("FromAccount", "123457");
            msg.put("Amount", "200.00");
            root.info(MarkerManager.getMarker("EVENT"), msg);

            List<String> list = appender.getMessages();

            assertTrue(list.get(0).endsWith(line1), "Expected line 1 to end with: " + line1 + " Actual " + list.get(0));
            assertTrue(list.get(1).endsWith(line2), "Expected line 2 to end with: " + line2 + " Actual " + list.get(1));
            assertTrue(
                    list.get(2).endsWith(lineEscaped3),
                    "Expected line 3 to end with: " + lineEscaped3 + " Actual " + list.get(2));
            assertTrue(
                    list.get(3).endsWith(lineEscaped4),
                    "Expected line 4 to end with: " + lineEscaped4 + " Actual " + list.get(3));

            appender.clear();

            ThreadContext.remove("loginId");

            root.debug("This is a test");

            list = appender.getMessages();
            assertTrue(list.isEmpty(), "No messages expected, found " + list.size());
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    /**
     * Test case for MDC exception conversion pattern.
     */
    @Test
    void testException() {
        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }
        // set up layout/appender
        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                true,
                "RequestContext",
                null,
                null,
                true,
                null,
                "ATM",
                null,
                "key1, key2, locale",
                null,
                "loginId",
                "%xEx",
                true,
                null,
                null);
        final ListAppender appender = new ListAppender("List", null, layout, true, false);
        appender.start();

        // set appender on root and set level to debug
        root.addAppender(appender);
        root.setLevel(Level.DEBUG);

        ThreadContext.put("loginId", "JohnDoe");

        // output starting message
        root.debug("starting mdc pattern test", new IllegalArgumentException("Test"));

        try {

            final List<String> list = appender.getMessages();

            assertTrue(list.size() > 1, "Not enough list entries");
            final String string = list.get(1);
            assertTrue(string.contains("IllegalArgumentException"), "No Exception in " + string);

            appender.clear();
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    /**
     * Test case for MDC logger field inclusion.
     */
    @Test
    void testMDCLoggerFields() {
        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }

        final LoggerFields[] loggerFields = new LoggerFields[] {
            LoggerFields.createLoggerFields(
                    new KeyValuePair[] {new KeyValuePair("source", "%C.%M")}, null, null, false),
            LoggerFields.createLoggerFields(
                    new KeyValuePair[] {new KeyValuePair("source2", "%C.%M")}, null, null, false)
        };

        // set up layout/appender
        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                true,
                "RequestContext",
                null,
                null,
                true,
                null,
                "ATM",
                null,
                "key1, key2, locale",
                null,
                null,
                null,
                true,
                loggerFields,
                null);
        final ListAppender appender = new ListAppender("List", null, layout, true, false);
        appender.start();

        // set appender on root and set level to debug
        root.addAppender(appender);
        root.setLevel(Level.DEBUG);

        // output starting message
        root.info("starting logger fields test");

        try {

            final List<String> list = appender.getMessages();
            assertTrue(!list.isEmpty(), "Not enough list entries");
            assertTrue(list.get(0).contains("Rfc5424LayoutTest.testMDCLoggerFields"), "No class/method");

            appender.clear();
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    @Test
    void testLoggerFields() {
        final String[] fields = new String[] {
            "[BAZ@32473 baz=\"org.apache.logging.log4j.core.layout.Rfc5424LayoutTest.testLoggerFields\"]",
            "[RequestContext@3692 bar=\"org.apache.logging.log4j.core.layout.Rfc5424LayoutTest.testLoggerFields\"]",
            "[SD-ID@32473 source=\"org.apache.logging.log4j.core.layout.Rfc5424LayoutTest.testLoggerFields\"]"
        };
        final List<String> expectedToContain = Arrays.asList(fields);

        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }

        final LoggerFields[] loggerFields = new LoggerFields[] {
            LoggerFields.createLoggerFields(
                    new KeyValuePair[] {new KeyValuePair("source", "%C.%M")}, "SD-ID", "32473", false),
            LoggerFields.createLoggerFields(
                    new KeyValuePair[] {new KeyValuePair("baz", "%C.%M"), new KeyValuePair("baz", "%C.%M")},
                    "BAZ",
                    "32473",
                    false),
            LoggerFields.createLoggerFields(new KeyValuePair[] {new KeyValuePair("bar", "%C.%M")}, null, null, false)
        };

        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                true,
                "RequestContext",
                null,
                null,
                true,
                null,
                "ATM",
                null,
                "key1, key2, locale",
                null,
                null,
                null,
                false,
                loggerFields,
                null);
        final ListAppender appender = new ListAppender("List", null, layout, true, false);
        appender.start();

        root.addAppender(appender);
        root.setLevel(Level.DEBUG);

        root.info("starting logger fields test");

        try {

            final List<String> list = appender.getMessages();
            assertTrue(!list.isEmpty(), "Not enough list entries");
            final String message = list.get(0);
            assertTrue(message.contains("Rfc5424LayoutTest.testLoggerFields"), "No class/method");
            for (final String value : expectedToContain) {
                assertTrue(message.contains(value), "Message expected to contain " + value + " but did not");
            }
            appender.clear();
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    @Test
    void testDiscardEmptyLoggerFields() {
        final String mdcId = "RequestContext";

        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }

        final LoggerFields[] loggerFields = new LoggerFields[] {
            LoggerFields.createLoggerFields(
                    new KeyValuePair[] {
                        new KeyValuePair("dummy", Strings.EMPTY), new KeyValuePair("empty", Strings.EMPTY)
                    },
                    "SD-ID",
                    "32473",
                    true),
            LoggerFields.createLoggerFields(
                    new KeyValuePair[] {new KeyValuePair("baz", "%C.%M"), new KeyValuePair("baz", "%C.%M")},
                    "BAZ",
                    "32473",
                    false),
            LoggerFields.createLoggerFields(new KeyValuePair[] {new KeyValuePair("bar", "%C.%M")}, null, null, false)
        };

        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                true,
                mdcId,
                null,
                null,
                true,
                null,
                "ATM",
                null,
                "key1, key2, locale",
                null,
                null,
                null,
                false,
                loggerFields,
                null);
        final ListAppender appender = new ListAppender("List", null, layout, true, false);
        appender.start();

        root.addAppender(appender);
        root.setLevel(Level.DEBUG);

        root.info("starting logger fields test");

        try {

            final List<String> list = appender.getMessages();
            assertTrue(!list.isEmpty(), "Not enough list entries");
            final String message = list.get(0);
            assertFalse(message.contains("SD-ID"), "SD-ID should have been discarded");
            assertTrue(message.contains("BAZ"), "BAZ should have been included");
            assertTrue(message.contains(mdcId), mdcId + "should have been included");
            appender.clear();
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    @Test
    void testSubstituteStructuredData() {
        final String mdcId = "RequestContext";

        final String expectedToContain = String.format("ATM %s MSG-ID - Message", PROCESSID);

        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }

        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                false,
                mdcId,
                null,
                null,
                true,
                null,
                "ATM",
                "MSG-ID",
                "key1, key2, locale",
                null,
                null,
                null,
                false,
                null,
                null);
        final ListAppender appender = new ListAppender("List", null, layout, true, false);
        appender.start();

        root.addAppender(appender);
        root.setLevel(Level.DEBUG);

        root.info("Message");

        try {
            final List<String> list = appender.getMessages();
            assertTrue(!list.isEmpty(), "Not enough list entries");
            final String message = list.get(0);
            assertTrue(message.contains(expectedToContain), "Not the expected message received");
            appender.clear();
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    @Test
    void testParameterizedMessage() {
        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }
        // set up appender
        final AbstractStringLayout layout = Rfc5424Layout.createLayout(
                Facility.LOCAL0,
                "Event",
                3692,
                true,
                "RequestContext",
                null,
                null,
                true,
                null,
                "ATM",
                null,
                "key1, key2, locale",
                null,
                null,
                null,
                true,
                null,
                null);

        final ListAppender appender = new ListAppender("List", null, layout, true, false);
        appender.start();

        // set appender on root and set level to debug
        root.addAppender(appender);
        root.setLevel(Level.DEBUG);
        root.info("Hello {}", "World");
        try {
            final List<String> list = appender.getMessages();
            assertTrue(!list.isEmpty(), "Not enough list entries");
            final String message = list.get(0);
            assertTrue(
                    message.contains("Hello World"), "Incorrect message. Expected - Hello World, Actual - " + message);
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    @Test
    void testLayoutBuilder() {
        for (final Appender appender : root.getAppenders().values()) {
            root.removeAppender(appender);
        }

        final AbstractStringLayout layout = new Rfc5424Layout.Rfc5424LayoutBuilder()
                .setFacility(Facility.LOCAL0)
                .setId("Event")
                .setEin("1234.56.7")
                .setIncludeMDC(true)
                .setMdcId("RequestContext")
                .setNewLine(true)
                .setAppName("ATM")
                .setMdcExcludes("key1, key2, locale")
                .setUseTlsMessageFormat(true)
                .build();

        final ListAppender appender = new ListAppender("List", null, layout, true, false);
        appender.start();

        root.addAppender(appender);
        root.setLevel(Level.DEBUG);
        root.info("Hello {}", "World");
        try {
            final List<String> list = appender.getMessages();
            assertTrue(!list.isEmpty(), "Not enough list entries");
            final String message = list.get(0);
            assertTrue(
                    message.contains("Hello World"), "Incorrect message. Expected - Hello World, Actual - " + message);
        } finally {
            root.removeAppender(appender);
            appender.stop();
        }
    }

    @Test
    void testLayoutBuilderDefaultValues() {
        final Rfc5424Layout layout = new Rfc5424Layout.Rfc5424LayoutBuilder().build();
        checkDefaultValues(layout);

        final Object obj = new PluginBuilder(pluginManager.getPluginType("Rfc5424Layout"))
                .withConfigurationNode(new Node())
                .withConfiguration(new DefaultConfiguration())
                .build();
        assertInstanceOf(Rfc5424Layout.class, obj);
        checkDefaultValues((Rfc5424Layout) obj);
    }

    private void checkDefaultValues(final Rfc5424Layout layout) {
        assertNotNull(layout);
        assertEquals(Facility.LOCAL0, layout.getFacility());
        assertEquals(String.valueOf(Rfc5424Layout.DEFAULT_ENTERPRISE_NUMBER), layout.getEnterpriseNumber());
        assertTrue(layout.isIncludeMdc());
        assertEquals(Rfc5424Layout.DEFAULT_MDCID, layout.getMdcId());
        assertEquals(Rfc5424Layout.DEFAULT_ID, layout.getDefaultId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"123456789", "0", "2147483647", "123.45.6.78.9", "0.0.0.0.0.0.0.0.0.0.0.0.0.0"})
    void testLayoutBuilderValidEids(final String eid) {
        final AbstractStringLayout layout =
                new Rfc5424Layout.Rfc5424LayoutBuilder().setEin(eid).build();

        assertNotNull(layout);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "someEid", "-1"})
    void testLayoutBuilderInvalidEids(final String eid) {
        final AbstractStringLayout layout =
                new Rfc5424Layout.Rfc5424LayoutBuilder().setEin(eid).build();

        assertNull(layout);
    }

    @Test
    void testFQDN() throws UnknownHostException {
        final String fqdn = InetAddress.getLocalHost().getCanonicalHostName();
        final Rfc5424Layout layout = Rfc5424Layout.newBuilder().build();
        assertThat(layout.getLocalHostName()).isEqualTo(fqdn);
    }

    @ParameterizedTest
    @CsvSource({"ISO-8859-1, café", "ISO-8859-1, \u20ac", "UTF-8, message", "UTF-8, café"})
    void testTlsFrameLengthUsesLayoutCharset(final String charsetName, final String message) {
        final Charset charset = Charset.forName(charsetName);
        final StringMap contextData = ContextDataFactory.createContextData();
        contextData.putValue("key", "value");
        final LogEvent event = Log4jLogEvent.newBuilder()
                .setTimeMillis(1L)
                .setMessage(new SimpleMessage(message))
                .setContextData(contextData)
                .build();
        final Rfc5424Layout.Rfc5424LayoutBuilder builder =
                Rfc5424Layout.newBuilder().setCharset(charset).setNewLine(true);
        final Rfc5424Layout unframedLayout = builder.build();
        final byte[] expectedPayload = unframedLayout.toSerializable(event).getBytes(charset);
        assertArrayEquals(expectedPayload, unframedLayout.toByteArray(event));

        final Rfc5424Layout framedLayout = builder.setUseTlsMessageFormat(true).build();
        final byte[] framedBytes = framedLayout.toByteArray(event);
        final String frame = new String(framedBytes, charset);
        final int separator = frame.indexOf(' ');
        final int advertisedLength = Integer.parseInt(frame.substring(0, separator));
        final int prefixLength = frame.substring(0, separator + 1).getBytes(charset).length;
        final byte[] payload = Arrays.copyOfRange(framedBytes, prefixLength, framedBytes.length);
        assertEquals(payload.length, advertisedLength);
        assertArrayEquals(expectedPayload, payload);
    }

    private static Map<String, String> attributeMap(String... keyValuePairs) {
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < keyValuePairs.length; i += 2) {
            result.put(keyValuePairs[i], keyValuePairs[i + 1]);
        }
        return result;
    }

    private static Rfc5424Layout buildRfc5424Layout(Map<String, String> attributes) {
        Node node = new Node();
        node.getAttributes().putAll(attributes);

        Object object = new PluginBuilder(pluginManager.getPluginType("Rfc5424Layout"))
                .withConfigurationNode(node)
                .withConfiguration(new DefaultConfiguration())
                .build();

        assertThat(object).isInstanceOf(Rfc5424Layout.class);
        return (Rfc5424Layout) object;
    }

    private static Stream<Arguments> testAcceptsDocumentedAttributesAndCompatibilityAliases() {
        return Stream.of(
                Arguments.of(
                        "documented attributes",
                        attributeMap(
                                "newLine",
                                "true",
                                "newLineEscape",
                                NEW_LINE_ESCAPE,
                                "useTlsMessageFormat",
                                "true",
                                "mdcRequired",
                                INCLUDED_KEYS)),
                Arguments.of(
                        "compatibility aliases",
                        attributeMap(
                                "includeNL",
                                "true",
                                "escapeNL",
                                NEW_LINE_ESCAPE,
                                "useTLSMessageFormat",
                                "true",
                                "required",
                                INCLUDED_KEYS)));
    }

    @ParameterizedTest
    @MethodSource
    void testAcceptsDocumentedAttributesAndCompatibilityAliases(
            String ignoredDisplayName, Map<String, String> attributes) {

        Rfc5424Layout layout = buildRfc5424Layout(attributes);

        assertThat(layout.isIncludeNewLine()).isTrue();
        // The field contains Matcher.quote() escaped value, so we expect the backslash to be escaped.
        assertThat(layout.getEscapeNewLine()).isEqualTo("\\\\n");
        assertThat(layout.isUseTlsMessageFormat()).isTrue();
        assertThat(layout.getMdcRequired()).containsExactly("key1", "key2", "locale");
    }

    private static Stream<Arguments> testAcceptsIncludeAttributesAndCompatibilityAliases() {
        return Stream.of(
                Arguments.of("documented attributes", attributeMap("mdcIncludes", INCLUDED_KEYS)),
                Arguments.of("compatibility aliases", attributeMap("includes", INCLUDED_KEYS)));
    }

    @ParameterizedTest
    @MethodSource
    void testAcceptsIncludeAttributesAndCompatibilityAliases(
            String ignoredDisplayName, Map<String, String> attributes) {

        Rfc5424Layout layout = buildRfc5424Layout(attributes);

        assertThat(layout.getMdcIncludes()).containsExactly("key1", "key2", "locale");
        assertThat(layout.getMdcExcludes()).isNullOrEmpty();
    }

    private static Stream<Arguments> testAcceptsExcludeAttributesAndCompatibilityAliases() {
        return Stream.of(
                Arguments.of("documented attributes", attributeMap("mdcExcludes", EXCLUDED_KEYS)),
                Arguments.of("compatibility aliases", attributeMap("excludes", EXCLUDED_KEYS)));
    }

    @ParameterizedTest
    @MethodSource
    void testAcceptsExcludeAttributesAndCompatibilityAliases(
            String ignoredDisplayName, Map<String, String> attributes) {

        Rfc5424Layout layout = buildRfc5424Layout(attributes);

        assertThat(layout.getMdcExcludes()).containsExactly("key3", "key4");
        assertThat(layout.getMdcIncludes()).isNullOrEmpty();
    }

    private static Stream<Arguments> testRejectsIncludesAndExcludesTogether() {
        return Stream.of(
                Arguments.of(
                        "documented attributes",
                        attributeMap("mdcIncludes", INCLUDED_KEYS, "mdcExcludes", EXCLUDED_KEYS)),
                Arguments.of(
                        "compatibility aliases", attributeMap("includes", INCLUDED_KEYS, "excludes", EXCLUDED_KEYS)));
    }

    @ParameterizedTest
    @MethodSource
    void testRejectsIncludesAndExcludesTogether(String ignoredDisplayName, Map<String, String> attributes) {

        Rfc5424Layout layout = buildRfc5424Layout(attributes);

        // If both includes and excludes are specified, the layout will ignore the includes and log an error about the
        // invalid configuration.
        assertThat(layout.getMdcExcludes()).containsExactly("key3", "key4");
        assertThat(layout.getMdcIncludes()).isNullOrEmpty();
    }

    private static LogEvent createLogEventWithMdcParamName(final String paramName) {
        final MutableInstant instant = new MutableInstant();
        instant.initFromEpochMilli(1L, 0);

        final StringMap contextData = ContextDataFactory.createContextData();
        contextData.putValue(paramName, "");

        return Log4jLogEvent.newBuilder()
                .setInstant(instant)
                .setMessage(new SimpleMessage("MSG"))
                .setContextData(contextData)
                .build();
    }

    private static Stream<Arguments> testParamNameSanitization() {
        return Stream.of(
                Arguments.of("validName", "[mdc@32473 validName=\"\"]"),
                Arguments.of("user name", "[mdc@32473 user?name=\"\"]"),
                Arguments.of("user=name", "[mdc@32473 user?name=\"\"]"),
                Arguments.of("user]name", "[mdc@32473 user?name=\"\"]"),
                Arguments.of("user\"name", "[mdc@32473 user?name=\"\"]"),
                Arguments.of("", "[mdc@32473 ?=\"\"]"),
                Arguments.of(
                        "0123456789012345678901234567890123456789",
                        "[mdc@32473 01234567890123456789012345678901=\"\"]"));
    }

    @ParameterizedTest
    @MethodSource
    void testParamNameSanitization(final String paramName, final String expectedStructuredData) {
        final Rfc5424Layout layout = Rfc5424Layout.newBuilder().build();

        final String actual = layout.toSerializable(createLogEventWithMdcParamName(paramName));

        final String expected = formatExpectedMessage(layout, expectedStructuredData);

        assertThat(actual).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "0000-06-15T12:00:00Z",
                "0001-06-15T12:00:00Z",
                "0099-06-15T12:00:00Z",
                "0999-06-15T12:00:00Z",
                "2025-06-15T12:00:00Z"
            })
    void testTimestampUsesProlepticGregorianYear(final String timestamp) {
        final Instant instant = Instant.parse(timestamp);
        final String expected = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS", Locale.ROOT)
                .withZone(ZoneId.systemDefault())
                .format(instant);
        final Rfc5424Layout layout = Rfc5424Layout.newBuilder().build();
        final LogEvent event = Log4jLogEvent.newBuilder()
                .setMessage(new SimpleMessage("message"))
                .setTimeMillis(instant.toEpochMilli())
                .build();
        assertThat(layout.toSerializable(event).split(" ")[1]).startsWith(expected);
    }

    @Test
    void testTimestampUsesZuluForUtc() {
        final TimeZone originalTimeZone = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            final Rfc5424Layout layout = Rfc5424Layout.newBuilder().build();
            final LogEvent event = Log4jLogEvent.newBuilder()
                    .setMessage(new SimpleMessage("message"))
                    .setTimeMillis(1L)
                    .build();
            assertThat(layout.toSerializable(event).split(" ")[1]).isEqualTo("1970-01-01T00:00:00.001Z");
        } finally {
            TimeZone.setDefault(originalTimeZone);
        }
    }

    private static String formatExpectedMessage(final Rfc5424Layout layout, final String expectedStructuredData) {

        final String timestamp = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(1L));

        return String.format(
                "<128>1 %s %s - %s - %s MSG", timestamp, layout.getLocalHostName(), PROCESSID, expectedStructuredData);
    }
}
