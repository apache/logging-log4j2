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
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.logging.log4j.core.appender.FileManager;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A rollover whose rename fails must not destroy the events in the active file, whatever {@code append} says.
 */
class RolloverFailedRenameTest {

    private static final Configuration CONFIGURATION = new NullConfiguration();

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void keepsEventsOfTheActiveFileWhenTheRenameFails(final boolean append) throws IOException {
        final Path active = directory.resolve("app.log");
        final RollingFileManager manager = RollingFileManager.getFileManager(
                active.toString(),
                unreachableArchivePattern(),
                append,
                false,
                NoOpTriggeringPolicy.INSTANCE,
                strategy(),
                null,
                PatternLayout.createDefaultLayout(),
                0,
                true,
                false,
                null,
                null,
                null,
                CONFIGURATION);

        writeAroundRollover(manager);

        assertThat(active).hasContent("first;second;");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void keepsEventsOfTheRandomAccessFileWhenTheRenameFails(final boolean append) throws IOException {
        final Path active = directory.resolve("app.log");
        final RollingFileManager manager = RollingRandomAccessFileManager.getRollingRandomAccessFileManager(
                active.toString(),
                unreachableArchivePattern(),
                append,
                true,
                RollingRandomAccessFileManager.DEFAULT_BUFFER_SIZE,
                NoOpTriggeringPolicy.INSTANCE,
                strategy(),
                null,
                PatternLayout.createDefaultLayout(),
                null,
                null,
                null,
                CONFIGURATION);

        writeAroundRollover(manager);

        assertThat(active).hasContent("first;second;");
    }

    /** A regular file in place of the archive directory makes every rename fail. */
    private String unreachableArchivePattern() throws IOException {
        final Path blocker = Files.write(directory.resolve("archive"), new byte[0]);
        return blocker.resolve("app-%d{yyyy}.log").toString();
    }

    private static RolloverStrategy strategy() {
        return DefaultRolloverStrategy.newBuilder().setConfig(CONFIGURATION).build();
    }

    private static void writeAroundRollover(final RollingFileManager manager) {
        try (final FileManager closing = manager) {
            write(manager, "first;");
            manager.rollover();
            write(manager, "second;");
        }
    }

    private static void write(final RollingFileManager manager, final String text) {
        final byte[] bytes = text.getBytes(UTF_8);
        manager.writeBytes(bytes, 0, bytes.length);
        manager.flush();
    }
}
