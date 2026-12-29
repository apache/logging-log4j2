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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import org.apache.logging.log4j.core.appender.rolling.action.Action;
import org.apache.logging.log4j.core.appender.rolling.action.CompositeAction;
import org.apache.logging.log4j.core.appender.rolling.action.DeleteAction;
import org.apache.logging.log4j.core.appender.rolling.action.IfFileName;
import org.apache.logging.log4j.core.appender.rolling.action.PathCondition;
import org.apache.logging.log4j.core.appender.rolling.action.ScriptCondition;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.apache.logging.log4j.core.script.Script;
import org.apache.logging.log4j.core.util.Constants;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junitpioneer.jupiter.SetSystemProperty;

/**
 * The delete actions of a direct write strategy run asynchronously, after the next file has been created.
 */
@SetSystemProperty(key = Constants.SCRIPT_LANGUAGES, value = "groovy")
class DirectWriteDeleteNextFileTest {

    private enum Setup {
        PATH_CONDITION,
        NESTED,
        SCRIPT_CONDITION
    }

    @TempDir
    Path dir;

    @ParameterizedTest
    @EnumSource(Setup.class)
    @Tag("groovy")
    void deleteActionKeepsTheFileBeingWritten(final Setup setup) throws IOException {
        final Configuration config = new DefaultConfiguration();
        config.initialize(); // creates the ScriptManager
        final boolean scripted = setup == Setup.SCRIPT_CONDITION;
        final ScriptCondition script = scripted
                ? ScriptCondition.createCondition(
                        new Script(
                                "select",
                                "groovy",
                                "pathList.findAll { it.path.fileName.toString().startsWith('test-') }"),
                        config)
                : null;
        final DeleteAction delete = DeleteAction.createDeleteAction(
                dir.toString(),
                false,
                1,
                false,
                null,
                scripted
                        ? PathCondition.EMPTY_ARRAY
                        : new PathCondition[] {IfFileName.createNameCondition("test-*.log", null)},
                script,
                config);
        final DirectWriteRolloverStrategy strategy = DirectWriteRolloverStrategy.newBuilder()
                .setCustomActions(new Action[] {
                    setup == Setup.NESTED ? new CompositeAction(Collections.singletonList(delete), false) : delete
                })
                .setConfig(config)
                .build();
        final RollingFileManager manager = RollingFileManager.getFileManager(
                null,
                dir.resolve("test-%i.log").toString(),
                true,
                true,
                NoOpTriggeringPolicy.createPolicy(),
                strategy,
                null,
                PatternLayout.createDefaultLayout(config),
                8192,
                true,
                false,
                null,
                null,
                null,
                config);
        try {
            manager.initialize();
            final Path previous = Paths.get(manager.getFileName());
            Files.write(previous, new byte[] {'a'});
            final Path other = Files.createFile(dir.resolve("other.log"));

            final RolloverDescription description = strategy.rollover(manager);
            final Path next = Paths.get(manager.getFileName());
            Files.write(next, new byte[] {'b'});
            description.getAsynchronous().execute();

            assertTrue(Files.exists(next), "the file being written is kept");
            assertFalse(Files.exists(previous), "a closed file which matches is deleted");
            assertTrue(Files.exists(other), "a file which does not match is kept");
            assertEquals(next, Paths.get(manager.getFileName()), "the index does not go back");

            delete.execute();
            assertFalse(Files.exists(next), "the file is only preserved during the rollover action");
        } finally {
            manager.close();
        }
    }
}
