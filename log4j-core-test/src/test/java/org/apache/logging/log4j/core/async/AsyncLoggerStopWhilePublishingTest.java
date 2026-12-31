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
package org.apache.logging.log4j.core.async;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;
import org.apache.logging.log4j.core.test.appender.ListAppender;
import org.apache.logging.log4j.core.test.junit.Tags;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.message.SimpleMessage;
import org.apache.logging.log4j.status.StatusData;
import org.apache.logging.log4j.test.ListStatusListener;
import org.apache.logging.log4j.test.junit.UsingStatusListener;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag(Tags.ASYNC_LOGGERS)
@UsingStatusListener
class AsyncLoggerStopWhilePublishingTest {

    @Test
    void eventIsReportedWhenContextStopsWhileItsMessageIsFormatted(final ListStatusListener statusListener) {
        final AsyncLoggerContext context = new AsyncLoggerContext(getClass().getSimpleName());
        try {
            context.start(createConfiguration());
            // The vararg translator is the default in web applications
            context.setUseThreadLocals(false);
            final ListAppender appender = context.getConfiguration().getAppender("List");

            context.getRootLogger().info(messageThatRunsWhenFormatted(context::stop));

            assertThat(context.isStopped()).isTrue();
            assertThat(appender.getEvents()).isEmpty();
            assertThat(statusListener.getStatusData())
                    .extracting(StatusData::getFormattedStatus)
                    .anyMatch(status -> status.contains("Ignoring log event after Log4j has been shut down."));
        } finally {
            context.stop();
        }
    }

    private static BuiltConfiguration createConfiguration() {
        final ConfigurationBuilder<BuiltConfiguration> builder = ConfigurationBuilderFactory.newConfigurationBuilder();
        return builder.add(builder.newAppender("List", "List"))
                .add(builder.newRootLogger(Level.INFO).add(builder.newAppenderRef("List")))
                .build(false);
    }

    private static Message messageThatRunsWhenFormatted(final Runnable action) {
        return new SimpleMessage("Concurrent with stop") {
            @Override
            public String getFormattedMessage() {
                action.run();
                return super.getFormattedMessage();
            }
        };
    }
}
