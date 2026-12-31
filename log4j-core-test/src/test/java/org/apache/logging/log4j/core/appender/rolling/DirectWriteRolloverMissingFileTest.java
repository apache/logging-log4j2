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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import org.apache.logging.log4j.core.appender.RollingFileAppender;
import org.apache.logging.log4j.core.appender.rolling.action.Action;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A {@code DirectWriteRolloverStrategy} rollover that finds no current file must not compress the next one.
 */
class DirectWriteRolloverMissingFileTest {

    @TempDir
    private Path directory;

    @Test
    void asynchronousActionKeepsFileWrittenAfterRollover() throws Exception {
        final NullConfiguration configuration = new NullConfiguration();
        final RollingFileAppender appender = RollingFileAppender.newBuilder()
                .setName("test")
                .setFilePattern(directory.resolve("app-%i.log.gz").toString())
                .setPolicy(SizeBasedTriggeringPolicy.createPolicy("1 MB"))
                .setConfiguration(configuration)
                .build();
        appender.start();
        try {
            final RollingFileManager manager = appender.getManager();
            // No event has been written yet, as on a startup rollover with `minSize="0"`.
            final RolloverDescription rollover = manager.getRolloverStrategy().rollover(manager);
            final Path next = Paths.get(manager.getFileName());
            Files.write(next, Collections.singletonList("event"));

            final Action asynchronous = rollover.getAsynchronous();
            if (asynchronous != null) {
                asynchronous.execute();
            }

            assertThat(next).usingCharset(StandardCharsets.UTF_8).hasContent("event");
        } finally {
            appender.stop();
            configuration.stop();
        }
    }
}
