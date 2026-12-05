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
package org.apache.logging.log4j.core.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Collectors;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.test.appender.ListAppender;
import org.apache.logging.log4j.core.test.junit.LoggerContextSource;
import org.apache.logging.log4j.core.test.junit.Named;
import org.apache.logging.log4j.core.util.Constants;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.message.SimpleMessage;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.SetSystemProperty;

/**
 * Verifies that a {@link ScriptFilter} whose script logs does not re-enter itself.
 *
 * @see <a href="https://github.com/apache/logging-log4j2/issues/3335">#3335</a>
 */
@SetSystemProperty(key = Constants.SCRIPT_LANGUAGES, value = "Groovy")
@Tag("groovy")
class ScriptFilterRecursionTest {

    @Test
    @LoggerContextSource("filter/ScriptFilterRecursionTest-deny.xml")
    void nestedEvaluationReturnsOnMismatchDeny(
            final LoggerContext context, @Named("List") final ListAppender appender) {
        final Logger logger = context.getLogger(ScriptFilterRecursionTest.class);
        logger.info("first");
        logger.info("second");
        assertThat(messages(appender)).containsExactly("first", "second");
    }

    @Test
    @LoggerContextSource("filter/ScriptFilterRecursionTest-neutral.xml")
    void nestedEvaluationReturnsOnMismatchNeutral(
            final LoggerContext context, @Named("List") final ListAppender appender) {
        final Logger logger = context.getLogger(ScriptFilterRecursionTest.class);
        logger.info("outer");
        assertThat(messages(appender)).containsExactly("from script", "outer");
    }

    @Test
    @LoggerContextSource("filter/ScriptFilterRecursionTest-neutral.xml")
    void nestedEvaluationWithParameterizedMessage(
            final LoggerContext context, @Named("List") final ListAppender appender) {
        final Logger logger = context.getLogger(ScriptFilterRecursionTest.class);
        logger.info("{} message", "outer");
        assertThat(messages(appender)).containsExactly("from script", "outer message");
    }

    @Test
    @LoggerContextSource("filter/ScriptFilterRecursionTest-neutral.xml")
    void nestedEvaluationWithMessageObject(final LoggerContext context, @Named("List") final ListAppender appender) {
        final Logger logger = context.getLogger(ScriptFilterRecursionTest.class);
        final Message message = new SimpleMessage("outer");
        logger.info(message);
        assertThat(messages(appender)).containsExactly("from script", "outer");
    }

    @Test
    @LoggerContextSource("filter/ScriptFilterRecursionTest-root.xml")
    void nestedEvaluationOnLoggerFilter(final LoggerContext context, @Named("List") final ListAppender appender) {
        final Logger logger = context.getLogger(ScriptFilterRecursionTest.class);
        logger.info("outer");
        assertThat(messages(appender)).containsExactly("from script", "outer");
    }

    private static List<String> messages(final ListAppender appender) {
        return appender.getEvents().stream()
                .map(event -> event.getMessage().getFormattedMessage())
                .collect(Collectors.toList());
    }
}
