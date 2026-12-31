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
package org.apache.logging.log4j.core.appender.rolling;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A restart with {@code DirectWriteRolloverStrategy} must not reopen an index whose only file is already compressed.
 */
class DirectWriteCompressedRestartTest {

    private static final String ARCHIVED = "archived event";

    private static final String FIRST = "first event, long enough to trigger a rollover";

    private static final String SECOND = "second event";

    private static final String SIZE_POLICY = "<SizeBasedTriggeringPolicy size=\"10\"/>";

    @TempDir
    private Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"RollingFile", "RollingRandomAccessFile"})
    void keepsCompressedArchiveAfterRestart(final String appender) throws Exception {
        final Path archive = compress("app-1.log.gz", ARCHIVED);

        logTwoEvents(appender, "app-%i.log.gz", SIZE_POLICY, "");

        assertThat(read(archive)).containsExactly(ARCHIVED);
        assertThat(readAll()).containsExactlyInAnyOrder(ARCHIVED, FIRST, SECOND);
    }

    // `RollingRandomAccessFile` does not roll over a direct-write file at startup, so only `RollingFile` is tested.
    @Test
    void keepsCompressedArchiveOnStartupRollover() throws Exception {
        final Path archive = compress("app-1.log.gz", ARCHIVED);

        // `minSize="0"` rolls over before the new file has been created.
        logTwoEvents("RollingFile", "app-%i.log.gz", "<OnStartupTriggeringPolicy minSize=\"0\"/>", "");

        assertThat(read(archive)).containsExactly(ARCHIVED);
        // The startup rollover compresses index 2, so the file being written must not have that index.
        assertThat(read(directory.resolve("app-3.log"))).containsExactly(FIRST, SECOND);
        assertThat(readAll()).containsExactlyInAnyOrder(ARCHIVED, FIRST, SECOND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RollingFile", "RollingRandomAccessFile"})
    void keepsCompressedArchiveWithDateAndTempPattern(final String appender) throws Exception {
        // Both years, so that the test also holds if it runs across New Year.
        final int year = Year.now().getValue();
        final Path archive = compress("app-" + year + "-1.log.gz", ARCHIVED);
        final Path nextYearArchive = compress("app-" + (year + 1) + "-1.log.gz", ARCHIVED);

        logTwoEvents(
                appender,
                "app-%d{yyyy}-%i.log.gz",
                SIZE_POLICY,
                " tempCompressedFilePattern=\"" + directory.resolve("tmp").resolve("app-%i.log.gz") + "\"");

        assertThat(read(archive)).containsExactly(ARCHIVED);
        assertThat(read(nextYearArchive)).containsExactly(ARCHIVED);
        assertThat(readAll()).containsExactlyInAnyOrder(ARCHIVED, ARCHIVED, FIRST, SECOND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RollingFile", "RollingRandomAccessFile"})
    void reopensIndexThatStillHasItsUncompressedFile(final String appender) throws Exception {
        // What an interrupted compression leaves behind: the source file and a partial copy.
        // The leftover is smaller than the size threshold, so the first event is appended to it.
        Files.write(directory.resolve("app-1.log"), "old\n".getBytes(StandardCharsets.UTF_8));
        Files.write(directory.resolve("app-1.log.gz"), new byte[] {31, -117});

        logTwoEvents(appender, "app-%i.log.gz", SIZE_POLICY, "");

        assertThat(read(directory.resolve("app-1.log.gz"))).containsExactly("old", FIRST);
        assertThat(readAll()).containsExactlyInAnyOrder("old", FIRST, SECOND);
    }

    private void logTwoEvents(
            final String appender, final String filePattern, final String policy, final String strategyAttributes)
            throws IOException {
        final String xml = "<Configuration><Appenders>"
                + "<" + appender + " name=\"file\" filePattern=\"" + directory.resolve(filePattern) + "\">"
                + "<PatternLayout pattern=\"%m%n\"/>"
                + policy
                + "<DirectWriteRolloverStrategy maxFiles=\"10\"" + strategyAttributes + "/>"
                + "</" + appender + ">"
                + "</Appenders><Loggers><Root level=\"info\"><AppenderRef ref=\"file\"/></Root></Loggers>"
                + "</Configuration>";
        final Path config = Files.write(directory.resolve("log4j2.xml"), xml.getBytes(StandardCharsets.UTF_8));
        // Closing the context waits for the asynchronous compression.
        try (final LoggerContext context = new LoggerContext("test", null, config.toUri())) {
            context.start();
            final Logger logger = context.getLogger("test");
            logger.info(FIRST);
            logger.info(SECOND);
        }
    }

    private Path compress(final String name, final String line) throws IOException {
        final Path file = directory.resolve(name);
        try (final OutputStream out = new GZIPOutputStream(Files.newOutputStream(file))) {
            out.write((line + '\n').getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private List<String> readAll() throws IOException {
        final List<Path> logs;
        try (final Stream<Path> files = Files.list(directory)) {
            logs = files.filter(file -> file.getFileName().toString().startsWith("app-"))
                    .collect(Collectors.toList());
        }
        final List<String> lines = new ArrayList<>();
        for (final Path log : logs) {
            lines.addAll(read(log));
        }
        return lines;
    }

    private static List<String> read(final Path file) throws IOException {
        try (final InputStream raw = Files.newInputStream(file);
                final InputStream in = file.toString().endsWith(".gz") ? new GZIPInputStream(raw) : raw;
                final BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.toList());
        }
    }
}
