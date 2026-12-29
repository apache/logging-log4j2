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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.apache.logging.log4j.core.appender.rolling.action.AbstractAction;
import org.apache.logging.log4j.core.appender.rolling.action.Action;

/**
 * The file that the delete actions running on the current thread must not delete, because an appender writes to it.
 */
public final class PreservedFile {

    private static final ThreadLocal<Path> CURRENT = new ThreadLocal<>();

    /**
     * Wraps an action so that the file is preserved while the action runs.
     *
     * @param action the action to run
     * @param file the file to preserve
     * @return the wrapping action
     */
    public static Action during(final Action action, final Path file) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(file, "file");
        return new AbstractAction() {
            @Override
            public boolean execute() throws IOException {
                CURRENT.set(file);
                try {
                    return action.execute();
                } finally {
                    CURRENT.remove();
                }
            }

            @Override
            public void close() {
                super.close();
                action.close();
            }

            @Override
            public boolean isComplete() {
                return super.isComplete() || action.isComplete();
            }

            @Override
            public String toString() {
                return action.toString();
            }
        };
    }

    /**
     * Returns whether the path denotes the file preserved on the current thread.
     *
     * @param path the path to test
     * @return whether the path must not be deleted
     * @throws IOException if the two files cannot be compared
     */
    public static boolean matches(final Path path) throws IOException {
        final Path file = CURRENT.get();
        return file != null && Files.exists(path) && Files.exists(file) && Files.isSameFile(path, file);
    }

    private PreservedFile() {}
}
