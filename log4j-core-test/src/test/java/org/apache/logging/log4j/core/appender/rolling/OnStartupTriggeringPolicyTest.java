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

    /**
     * A file whose creation time is reported with whole-second resolution must not be treated as older than the JVM
     * when it was created within the same second the JVM started.
     *
     * @see <a href="https://github.com/apache/logging-log4j2/issues/4552">Issue #4552</a>
     */
    @Test
    void testFileWithWholeSecondCreationTimeIsNotOlderThanStartupInSameSecond() {
        // File created at …529.6, reported with whole-second resolution as …529.000;
        // JVM started at …529.562. Rounding the start time up to …530.000 made the file look older.
        assertFalse(OnStartupTriggeringPolicy.isFileOlderThanStartup(1755031149000L, 1755031149562L));
        // A file created a full second before the JVM start still rolls.
        assertTrue(OnStartupTriggeringPolicy.isFileOlderThanStartup(1755031148000L, 1755031149562L));
        // Sub-second precision is preserved: a file created just before the JVM start still rolls.
        assertTrue(OnStartupTriggeringPolicy.isFileOlderThanStartup(1755031148500L, 1755031149562L));
    }

    @ParameterizedTest
    @CsvSource({
        "1755031147200, 1755031147000, false",
        "1755031147600, 1755031147900, false",
        "1755031147000, 1755031147000, false",
        "1755031147200, 1755031146000, true",
        // #4552: the file time and the JVM start time fall in the same second, so with whole-second
        // resolution the file cannot be proven older than the JVM and must not roll.
        "1755031147600, 1755031147000, false"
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
