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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DirectWriteRolloverStrategyIndexTest {

    @Test
    void resetsIndexWhenTheDatePatternChanges(@TempDir final Path directory) throws Exception {
        final long firstDay = LocalDateTime.of(2025, 1, 1, 12, 0)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli();
        final long secondDay = LocalDateTime.of(2025, 1, 2, 12, 0)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli();
        final String pattern =
                directory.resolve("log_%d{yyyyMMdd}_%i.txt").toString().replace('\\', '/');
        final PatternProcessor processor = new PatternProcessor(pattern);
        processor.setPrevFileTime(firstDay);
        processor.setCurrentFileTime(firstDay);
        final RollingFileManager manager = mock(RollingFileManager.class);
        when(manager.isDirectWrite()).thenReturn(true);
        when(manager.getPatternProcessor()).thenReturn(processor);
        final DirectWriteRolloverStrategy strategy = DirectWriteRolloverStrategy.newBuilder()
                .setConfig(new NullConfiguration())
                .setMaxFiles("100")
                .build();

        Files.write(directory.resolve("log_20250101_1.txt"), "first".getBytes(StandardCharsets.UTF_8));
        Files.write(directory.resolve("log_20250101_2.txt"), "second".getBytes(StandardCharsets.UTF_8));
        assertEquals(directory.resolve("log_20250101_2.txt"), Paths.get(strategy.getCurrentFileName(manager)));
        strategy.rollover(manager);
        assertEquals(directory.resolve("log_20250101_3.txt"), Paths.get(strategy.getCurrentFileName(manager)));
        Files.write(directory.resolve("log_20250101_3.txt"), "third".getBytes(StandardCharsets.UTF_8));

        processor.setCurrentFileTime(secondDay);
        strategy.rollover(manager);
        assertEquals(directory.resolve("log_20250102_1.txt"), Paths.get(strategy.getCurrentFileName(manager)));
        Files.write(directory.resolve("log_20250102_1.txt"), "next day".getBytes(StandardCharsets.UTF_8));
        processor.setPrevFileTime(secondDay);
        strategy.rollover(manager);
        assertEquals(directory.resolve("log_20250102_2.txt"), Paths.get(strategy.getCurrentFileName(manager)));
        Files.write(directory.resolve("log_20250102_2.txt"), "next file".getBytes(StandardCharsets.UTF_8));

        final long thirdDay = LocalDateTime.of(2025, 1, 3, 12, 0)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli();
        Files.write(directory.resolve("log_20250103_7.txt"), "existing".getBytes(StandardCharsets.UTF_8));
        processor.setCurrentFileTime(thirdDay);
        strategy.rollover(manager);
        assertEquals(directory.resolve("log_20250103_8.txt"), Paths.get(strategy.getCurrentFileName(manager)));
    }
}
