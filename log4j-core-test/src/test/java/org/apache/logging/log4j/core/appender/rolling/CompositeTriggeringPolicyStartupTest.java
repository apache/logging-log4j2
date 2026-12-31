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

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Arrays.asList;
import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Tests that the startup rollover of {@link OnStartupTriggeringPolicy} happens before other policies of a
 * {@link CompositeTriggeringPolicy} are initialized, whatever the declared order.
 */
class CompositeTriggeringPolicyStartupTest {

    private static final String OLD_EVENT = "old-event";

    private final Configuration configuration = new NullConfiguration();

    @TempDir
    Path tempDir;

    @AfterEach
    void stopScheduler() {
        configuration.getScheduler().stop();
    }

    static Stream<Arguments> policiesDeclaredBeforeOnStartup() {
        return Stream.of(
                Arguments.of("time", "", "HEADER\n", 1),
                Arguments.of("time", "", "", 0),
                Arguments.of("time", "-%i", "HEADER\n", 1),
                Arguments.of("cron", "", "", 1));
    }

    @ParameterizedTest(name = "{0} policy, index \"{1}\", header \"{2}\", minSize {3}")
    @MethodSource("policiesDeclaredBeforeOnStartup")
    void startupRolloverKeepsTheOnlyArchiveOfThePreviousPeriod(
            final String otherPolicy, final String index, final String header, final long minSize) throws IOException {
        // Given an active file last written two days ago
        final Instant fileTime = Instant.now().minus(Duration.ofDays(2));
        final Path active = Files.write(tempDir.resolve("app.log"), (OLD_EVENT + "\n").getBytes(UTF_8));
        final TriggeringPolicy policy = CompositeTriggeringPolicy.createPolicy(
                "cron".equals(otherPolicy)
                        ? CronTriggeringPolicy.createPolicy(configuration, "false", "0 0 0 * * ?")
                        : TimeBasedTriggeringPolicy.newBuilder().build(),
                OnStartupTriggeringPolicy.createPolicy(minSize));

        // When the appender starts and logs its first event
        try (final TestManager manager = new TestManager(
                active, tempDir + "/app-%d{yyyy-MM-dd}" + index + ".log", fileTime.toEpochMilli(), policy, header)) {
            manager.initialize();
            manager.log("new-event");
        }

        // Then the old events are in the only archive, named after their date
        final String date =
                fileTime.atZone(ZoneId.systemDefault()).toLocalDate().toString();
        final Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("app-" + date + (index.isEmpty() ? "" : "-1") + ".log", singletonList(OLD_EVENT));
        expected.put("app.log", header.isEmpty() ? singletonList("new-event") : asList("HEADER", "new-event"));
        assertThat(readFiles()).containsExactlyEntriesOf(expected);
    }

    private Map<String, List<String>> readFiles() throws IOException {
        final Map<String, List<String>> contents = new LinkedHashMap<>();
        final List<Path> files = new ArrayList<>();
        try (final Stream<Path> stream = Files.list(tempDir)) {
            stream.sorted().forEach(files::add);
        }
        for (final Path file : files) {
            contents.put(file.getFileName().toString(), Files.readAllLines(file));
        }
        return contents;
    }

    /** A manager for an existing file with a chosen file time, which a test cannot set portably on disk. */
    private final class TestManager extends RollingFileManager {

        private TestManager(
                final Path active,
                final String pattern,
                final long fileTime,
                final TriggeringPolicy policy,
                final String header)
                throws IOException {
            super(
                    null,
                    active.toString(),
                    pattern,
                    (OutputStream) Files.newOutputStream(active, StandardOpenOption.APPEND),
                    true,
                    false,
                    Files.size(active),
                    fileTime,
                    policy,
                    DefaultRolloverStrategy.newBuilder()
                            .setConfig(configuration)
                            .build(),
                    null,
                    PatternLayout.newBuilder()
                            .setPattern("%m%n")
                            .setHeader(header)
                            .build(),
                    null,
                    null,
                    null,
                    false,
                    ByteBuffer.allocate(8192));
        }

        private void log(final String message) {
            checkRollover(Log4jLogEvent.newBuilder()
                    .setTimeMillis(System.currentTimeMillis())
                    .build());
            final byte[] bytes = (message + "\n").getBytes(UTF_8);
            writeBytes(bytes, 0, bytes.length);
            flush();
        }
    }
}
