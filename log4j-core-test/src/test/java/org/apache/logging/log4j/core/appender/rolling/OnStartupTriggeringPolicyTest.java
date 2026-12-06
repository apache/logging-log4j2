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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.apache.logging.log4j.core.util.datetime.FastDateFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests {@link OnStartupTriggeringPolicy}.
 */
class OnStartupTriggeringPolicyTest {

    private static final String TARGET_PATTERN = "/test1-%d{MM-dd-yyyy}-%i.log";
    private static final String TEST_DATA = "Hello world!";
    private static final FastDateFormat formatter = FastDateFormat.getInstance("MM-dd-yyyy");

    @TempDir
    Path tempDir;

    @Test
    void testFileCreatedAfterJvmStartIsNotOlderThanStartTimeAtSecondPrecision() {
        final long startupTime = 1755031147175L;
        final long fileCreationTime = 1755031147480L;
        final long fileTime = RollingFileManager.alignMillisToSecond(fileCreationTime);
        assertFalse(OnStartupTriggeringPolicy.isFileOlderThanStartup(fileTime, startupTime));
        assertTrue(OnStartupTriggeringPolicy.isFileOlderThanStartup(fileTime - 1000, startupTime));
        assertFalse(OnStartupTriggeringPolicy.isFileOlderThanStartup(1755031147900L, 1755031147600L));
    }

    @ParameterizedTest
    @CsvSource({
        "1755031147200, 1755031147000, false",
        "1755031147600, 1755031147900, false",
        "1755031147000, 1755031147000, false",
        "1755031147200, 1755031146000, true",
        "1755031147600, 1755031147000, true"
    })
    void testInitializeRollsOnlyFilesOlderThanStartup(
            final long startTime, final long fileTime, final boolean expectedRollover) {
        final RollingFileManager manager = mock(RollingFileManager.class);
        when(manager.getFileTime()).thenReturn(fileTime);
        when(manager.getFileSize()).thenReturn(1L);

        new OnStartupTriggeringPolicy(1, startTime).initialize(manager);

        verify(manager, times(expectedRollover ? 1 : 0)).rollover();
    }

    @Test
    void testCreatePolicyRollsFileOlderThanJvmStart() {
        final RollingFileManager manager = mock(RollingFileManager.class);
        when(manager.getFileTime()).thenReturn(0L);
        when(manager.getFileSize()).thenReturn(1L);

        OnStartupTriggeringPolicy.createPolicy(1).initialize(manager);

        verify(manager).rollover();
    }

    /**
     * A file created on demand by the running JVM must not be rolled over when a second
     * {@code LoggerContext} configures an appender on the same file.
     *
     * @see <a href="https://github.com/apache/logging-log4j2/issues/4551">Issue #4551</a>
     */
    @Test
    void testSecondContextDoesNotRollFileCreatedOnDemandByFirstContext() throws Exception {
        final Configuration configuration = new DefaultConfiguration();
        final Path target = tempDir.resolve("test.log");
        final String pattern = tempDir.resolve("test-%d{yyyy-MM-dd}-%i.log").toString();
        final PatternLayout layout = PatternLayout.newBuilder()
                .setPattern("%msg")
                .setConfiguration(configuration)
                .build();
        final RolloverStrategy strategy = DefaultRolloverStrategy.newBuilder()
                .setConfig(configuration)
                .build();
        final OnStartupTriggeringPolicy policy = OnStartupTriggeringPolicy.createPolicy(1);

        try (final RollingFileManager manager = RollingFileManager.getFileManager(
                target.toString(),
                pattern,
                true,
                false,
                policy,
                strategy,
                null,
                layout,
                8192,
                true,
                true,
                null,
                null,
                null,
                configuration)) {
            assertNotNull(manager);
            assertFalse(Files.exists(target), "File must not exist before the first event");
            assertEquals(0, manager.getFileTime(), "No file time before the file is created");

            // First context writes one event: the file is created on demand.
            final byte[] event = TEST_DATA.getBytes(StandardCharsets.UTF_8);
            manager.writeToDestination(event, 0, event.length);
            assertTrue(Files.exists(target), "File must exist after the first event");
            assertEquals(
                    TEST_DATA, new String(Files.readAllBytes(target), StandardCharsets.UTF_8));

            // The manager must have recorded the file time when it created the file.
            assertTrue(manager.getFileTime() > 0, "File time must be recorded when the file is created");

            // Second context configures an appender on the same file: a fresh policy initializes
            // against the shared manager and must not roll the file over.
            OnStartupTriggeringPolicy.createPolicy(1).initialize(manager);

            assertEquals(
                    TEST_DATA,
                    new String(Files.readAllBytes(target), StandardCharsets.UTF_8),
                    "File must not have been rolled over");
            try (final Stream<Path> contents = Files.list(tempDir)) {
                final List<Path> files = contents.collect(Collectors.toList());
                assertEquals(1, files.size(), "No rolled file must exist, files = " + files);
                assertEquals(target, files.get(0));
            }
        }
    }

    @Test
    void testPolicy() throws Exception {
        final Configuration configuration = new DefaultConfiguration();
        final Path target = tempDir.resolve("testfile");
        final long timeStamp = Instant.now().minus(Duration.ofDays(1)).toEpochMilli();
        final String expectedDate = formatter.format(timeStamp);
        final Path rolled = tempDir.resolve("test1-" + expectedDate + "-1.log");
        final long copied;
        try (final InputStream is = new ByteArrayInputStream(TEST_DATA.getBytes(StandardCharsets.UTF_8))) {
            copied = Files.copy(is, target, StandardCopyOption.REPLACE_EXISTING);
        }
        final long size = Files.size(target);
        assertTrue(size > 0);
        assertEquals(copied, size);

        final FileTime fileTime = FileTime.fromMillis(timeStamp);
        final BasicFileAttributeView attrs = Files.getFileAttributeView(target, BasicFileAttributeView.class);
        attrs.setTimes(fileTime, fileTime, fileTime);

        /*
         * POSIX does not define a file creation timestamp.
         * Depending on the system `creationTime` might be:
         *  * 0,
         *  * the last modification time
         *  * or the time the file was actually created.
         *
         * This test fails if the latter occurs, since the file is created after the JVM.
         */
        final FileTime creationTime = attrs.readAttributes().creationTime();
        assumeTrue(creationTime.equals(fileTime) || creationTime.toMillis() == 0L);

        final PatternLayout layout = PatternLayout.newBuilder()
                .setPattern("%msg")
                .setConfiguration(configuration)
                .build();
        final RolloverStrategy strategy = DefaultRolloverStrategy.newBuilder()
                .setCompressionLevelStr("0")
                .setStopCustomActionsOnError(true)
                .setConfig(configuration)
                .build();
        final OnStartupTriggeringPolicy policy = OnStartupTriggeringPolicy.createPolicy(1);

        try (final RollingFileManager manager = RollingFileManager.getFileManager(
                target.toString(),
                tempDir.toString() + TARGET_PATTERN,
                true,
                false,
                policy,
                strategy,
                null,
                layout,
                8192,
                true,
                false,
                null,
                null,
                null,
                configuration)) {
            manager.initialize();
            final String files;
            try (final Stream<Path> contents = Files.list(tempDir)) {
                files = contents.map(Path::toString).collect(Collectors.joining(", ", "[", "]"));
            }
            assertTrue(Files.exists(target), target + ", files = " + files);
            assertEquals(0, Files.size(target), target.toString());
            assertTrue(Files.exists(rolled), "Missing: " + rolled + ", files on disk = " + files);
            assertEquals(size, Files.size(rolled), rolled.toString());
        }
    }
}
