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

import static org.apache.logging.log4j.core.appender.rolling.AbstractRolloverStrategy.preferUncompressed;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Which of two files with the same index represents it, independently of the directory iteration order.
 */
class EligibleFilePreferenceTest {

    private static final Path SOURCE = Paths.get("logs", "app-1.log");

    @ParameterizedTest
    @EnumSource(FileExtension.class)
    void prefersTheSourceOfACompressedCopyInEitherOrder(final FileExtension extension) {
        final Path copy = Paths.get("logs", "app-1.log" + extension.getExtension());

        assertThat(preferUncompressed(SOURCE, copy)).isEqualTo(SOURCE);
        assertThat(preferUncompressed(copy, SOURCE)).isEqualTo(SOURCE);
    }

    // A stray file must not take the place of an archive just because it has no compression extension.
    @ParameterizedTest
    @ValueSource(strings = {"app-1.log.bak", "app-1.log.gz.tmp", "app-01.log"})
    void keepsTheFileListedLastForUnrelatedPairs(final String name) {
        final Path archive = Paths.get("logs", "app-1.log.gz");
        final Path other = Paths.get("logs", name);

        assertThat(preferUncompressed(other, archive)).isEqualTo(archive);
        assertThat(preferUncompressed(archive, other)).isEqualTo(other);
    }
}
