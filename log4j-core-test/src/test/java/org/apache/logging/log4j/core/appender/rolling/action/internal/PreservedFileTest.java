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
package org.apache.logging.log4j.core.appender.rolling.action.internal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.apache.logging.log4j.core.appender.rolling.action.AbstractAction;
import org.apache.logging.log4j.core.appender.rolling.action.Action;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PreservedFileTest {

    private static final class NoOpAction extends AbstractAction {
        @Override
        public boolean execute() {
            return true;
        }
    }

    @TempDir
    Path dir;

    @Test
    void aMissingFileMatchesNothing() throws IOException {
        final Path existing = Files.createFile(dir.resolve("existing.log"));
        final Path missing = dir.resolve("missing.log");

        assertFalse(matchesWhilePreserving(missing, existing), "the preserved file does not exist yet");
        assertFalse(matchesWhilePreserving(existing, missing), "the tested file does not exist");
        assertTrue(matchesWhilePreserving(existing, existing));
    }

    private static boolean matchesWhilePreserving(final Path preserved, final Path tested) throws IOException {
        return PreservedFile.during(
                        new AbstractAction() {
                            @Override
                            public boolean execute() throws IOException {
                                return PreservedFile.matches(tested);
                            }
                        },
                        preserved)
                .execute();
    }

    @Test
    void closeReachesTheWrappedAction() {
        final NoOpAction action = new NoOpAction();

        PreservedFile.during(action, Paths.get("next.log")).close();

        assertTrue(action.isInterrupted());
    }

    @Test
    void completionOfTheWrappedActionIsReported() {
        final NoOpAction action = new NoOpAction();
        final Action wrapper = PreservedFile.during(action, Paths.get("next.log"));
        assertFalse(wrapper.isComplete());

        action.run();

        assertTrue(wrapper.isComplete());
    }
}
