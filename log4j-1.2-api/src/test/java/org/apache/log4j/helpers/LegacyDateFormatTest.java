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
package org.apache.log4j.helpers;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.stream.Stream;
import org.apache.log4j.PatternLayout;
import org.apache.log4j.spi.LoggingEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Isolated
class LegacyDateFormatTest {

    static Stream<Arguments> dateFormats() {
        final TimeZone utc = TimeZone.getTimeZone("UTC");
        return Stream.of(
                Arguments.of(new AbsoluteTimeDateFormat(utc), "HH:mm:ss,SSS"),
                Arguments.of(new ISO8601DateFormat(utc), "yyyy-MM-dd HH:mm:ss,SSS"),
                Arguments.of(new DateTimeDateFormat(utc), "dd MMM yyyy HH:mm:ss,SSS"));
    }

    @ParameterizedTest
    @MethodSource("dateFormats")
    void formatsTimestampsAcrossEpoch(final DateFormat format, final String pattern) {
        final SimpleDateFormat expected = new SimpleDateFormat(pattern);
        expected.setTimeZone(format.getTimeZone());

        // Exercise cached seconds on both sides of the epoch, in both directions.
        final long[] timestamps = {-2001, -1001, -1000, -999, -1, 0, 1, 999, 1000, 1, -1, -999, -1000, -1001};
        assertAll(Arrays.stream(timestamps).mapToObj(timestamp -> () -> {
            final Date date = new Date(timestamp);
            assertEquals(expected.format(date), format.format(date), "timestamp " + timestamp);
        }));
    }

    @Test
    void namedPatternLayoutDoesNotShareTheLegacyDateFormatCache() {
        final TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            final long timestamp = 123456789L;
            final DateFormat otherTimeZone = new ISO8601DateFormat(TimeZone.getTimeZone("America/New_York"));
            otherTimeZone.format(new Date(timestamp - 1000));
            otherTimeZone.format(new Date(timestamp));
            final PatternLayout layout = new PatternLayout("%d{iso8601}");
            assertEquals("1970-01-02 10:17:36,789", layout.format(event(timestamp)));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    static Stream<Arguments> layoutPatterns() {
        return Stream.of(
                Arguments.of("%d", "yyyy-MM-dd HH:mm:ss,SSS"),
                Arguments.of("%d{iso8601}", "yyyy-MM-dd HH:mm:ss,SSS"),
                Arguments.of("%d{ABSOLUTE}", "HH:mm:ss,SSS"),
                Arguments.of("%d{DATE}", "dd MMM yyyy HH:mm:ss,SSS"),
                Arguments.of("%d{u}", "u"),
                Arguments.of("%d{S}", "S"));
    }

    @ParameterizedTest
    @MethodSource("layoutPatterns")
    void patternLayoutPreservesLegacyDatePatterns(final String conversionPattern, final String datePattern) {
        final TimeZone previousZone = TimeZone.getDefault();
        final Locale previousLocale = Locale.getDefault(Locale.Category.FORMAT);
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            final PatternLayout layout = new PatternLayout(conversionPattern);
            final DateFormat expected = new SimpleDateFormat(datePattern);
            final long[] timestamps = {-1, -1, 0, 1, -1, -1000, -1001, 999, 1000};
            assertAll(Arrays.stream(timestamps)
                    .mapToObj(timestamp -> () -> assertEquals(
                            expected.format(new Date(timestamp)),
                            layout.format(event(timestamp)),
                            "timestamp " + timestamp)));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previousLocale);
            TimeZone.setDefault(previousZone);
        }
    }

    @Test
    void patternLayoutPreservesHistoricalAndNonGregorianDates() {
        final TimeZone previousZone = TimeZone.getDefault();
        final Locale previousLocale = Locale.getDefault(Locale.Category.FORMAT);
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            final long historicalTimestamp = -62167219200000L;
            final DateFormat historical = new ISO8601DateFormat();
            final String historicalExpected = historical.format(new Date(historicalTimestamp));
            // Compare uncached formatting, since the legacy ISO8601 cache assumes a four-digit year.
            historical.format(new Date(historicalTimestamp - 1000));
            assertEquals(historicalExpected, new PatternLayout("%d{ISO8601}").format(event(historicalTimestamp)));
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("th-TH"));
            final long thaiTimestamp = 1234567L;
            final DateFormat buddhist = new ISO8601DateFormat();
            buddhist.format(new Date(thaiTimestamp - 1000));
            assertEquals(
                    buddhist.format(new Date(thaiTimestamp)),
                    new PatternLayout("%d{ISO8601}").format(event(thaiTimestamp)));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previousLocale);
            TimeZone.setDefault(previousZone);
        }
    }

    @Test
    void patternLayoutPreservesOffsetsWithSeconds() {
        final TimeZone previous = TimeZone.getDefault();
        try {
            // The offset was -00:44:30 until January 1972.
            TimeZone.setDefault(TimeZone.getTimeZone("Africa/Monrovia"));
            final PatternLayout layout = new PatternLayout("%d{ISO8601}");
            assertEquals("1969-12-31 23:15:30,000", layout.format(event(0)));
            assertEquals("2020-01-01 00:00:00,000", layout.format(event(1577836800000L)));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    private static LoggingEvent event(final long timestamp) {
        return new LoggingEvent(null, null, timestamp, null, null, null);
    }
}
