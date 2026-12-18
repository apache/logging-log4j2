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
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.plugins.di.DI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisabledOnOs(OS.WINDOWS)
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class RollingAppenderPosixAttributeResolvedNameTest {

    private static final String PROPERTY = "RollingAppenderPosixAttributeResolvedNameTest.target";

    private static final String LOOKUP = "${sys:" + PROPERTY + "}";

    private static final String DEFAULT_ROLLOVER = "<DefaultRolloverStrategy max=\"5\"/>";

    private static final String DIRECT_WRITE_ROLLOVER = "<DirectWriteRolloverStrategy maxFiles=\"5\"/>";

    @TempDir
    Path dir;

    @AfterEach
    void cleanUp() {
        ThreadContext.remove("tenant");
        System.clearProperty(PROPERTY);
    }

    @ParameterizedTest
    @CsvSource({"true," + LOOKUP, "true,acme", "false," + LOOKUP, "false,acme"})
    void attributesAreAppliedToTheRolledFileOnly(final boolean directWrite, final String tenant) throws Exception {
        final Path logs = Files.createDirectories(dir.resolve("logs"));
        final Path other = Files.createDirectories(dir.resolve("other")).resolve("unrelated-1.log.gz");
        Files.write(other, "unrelated\n".getBytes(StandardCharsets.UTF_8));
        Files.setPosixFilePermissions(other, PosixFilePermissions.fromString("rw-------"));
        System.setProperty(PROPERTY, "../other/unrelated");

        final LoggerContext context = new LoggerContext(
                getClass().getSimpleName(),
                null,
                writeConfiguration(directWrite).toUri(),
                DI.createInitializedFactory());
        context.start();
        try {
            ThreadContext.put("tenant", tenant);
            final Logger logger = context.getLogger(getClass());
            final String filler = new String(new char[200]).replace('\0', 'x');
            for (int i = 0; i < 12; i++) {
                logger.info("{} {}", i, filler);
            }
        } finally {
            context.stop(30, TimeUnit.SECONDS);
        }

        final Path rolled = logs.resolve(tenant + "-1.log.gz");
        assertThat(rolled).exists();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(rolled)))
                .isEqualTo("rw-rw-rw-");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(other)))
                .isEqualTo("rw-------");
    }

    private Path writeConfiguration(final boolean directWrite) throws Exception {
        final String fileName = directWrite ? "" : " fileName=\"" + dir + "/logs/app.log\"";
        final String configuration = "<Configuration status=\"WARN\"><Appenders>"
                + "<RollingFile name=\"R\"" + fileName
                + " filePattern=\"" + dir + "/logs/$${ctx:tenant}-%i.log.gz\""
                + " filePermissions=\"rw-rw-rw-\">"
                + "<PatternLayout pattern=\"%m%n\"/>"
                + "<Policies><SizeBasedTriggeringPolicy size=\"1 KB\"/></Policies>"
                + (directWrite ? DIRECT_WRITE_ROLLOVER : DEFAULT_ROLLOVER)
                + "</RollingFile></Appenders>"
                + "<Loggers><Root level=\"info\"><AppenderRef ref=\"R\"/></Root></Loggers>"
                + "</Configuration>";
        return Files.write(dir.resolve("log4j2.xml"), configuration.getBytes(StandardCharsets.UTF_8));
    }
}
