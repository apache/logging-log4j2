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
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * An interrupted compression leaves an archive next to its partial compressed copy. A later rollover must not
 * overwrite the complete one.
 */
class RolloverInterruptedCompressionTest {

    private static final Configuration CONFIGURATION = new NullConfiguration();

    @TempDir
    Path directory;

    // Directory iteration order depends on the names, so several base names cover both orders.
    @ParameterizedTest
    @CsvSource({
        "app,min,1", "server,min,1", "audit,min,1", "access,min,1",
        "app,max,3", "server,max,3", "audit,max,3", "access,max,3"
    })
    void keepsTheCompleteArchive(final String name, final String fileIndex, final int newest) throws IOException {
        Files.write(directory.resolve(name + "-" + newest + ".log"), "complete-archive".getBytes(UTF_8));
        Files.write(directory.resolve(name + "-" + newest + ".log.gz"), new byte[] {31, -117});
        final Path active = directory.resolve(name + ".log");

        // Closing the manager waits for the asynchronous compression.
        try (final RollingFileManager manager = RollingFileManager.getFileManager(
                active.toString(),
                directory.resolve(name + "-%i.log.gz").toString(),
                true,
                false,
                NoOpTriggeringPolicy.INSTANCE,
                DefaultRolloverStrategy.newBuilder()
                        .setFileIndex(fileIndex)
                        .setMax("3")
                        .setConfig(CONFIGURATION)
                        .build(),
                null,
                PatternLayout.createDefaultLayout(),
                0,
                true,
                false,
                null,
                null,
                null,
                CONFIGURATION)) {
            final byte[] event = "new-event".getBytes(UTF_8);
            manager.writeBytes(event, 0, event.length);
            manager.rollover();
        }

        assertThat(plainContents()).contains("complete-archive");
    }

    private List<String> plainContents() throws IOException {
        try (final Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.toString().endsWith(".log"))
                    .map(RolloverInterruptedCompressionTest::read)
                    .collect(Collectors.toList());
        }
    }

    private static String read(final Path file) {
        try {
            return new String(Files.readAllBytes(file), UTF_8);
        } catch (final IOException e) {
            throw new AssertionError(e);
        }
    }
}
