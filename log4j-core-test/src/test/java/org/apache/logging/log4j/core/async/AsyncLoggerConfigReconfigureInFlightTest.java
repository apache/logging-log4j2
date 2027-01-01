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

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.test.appender.ListAppender;
import org.apache.logging.log4j.core.test.junit.Tags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A reconfiguration must not stop the {@code AsyncLoggerConfig} disruptor while a thread is still logging to it.
 */
@Tag(Tags.ASYNC_LOGGERS)
class AsyncLoggerConfigReconfigureInFlightTest {

    @Test
    void deliversEventThatIsInFlightDuringReconfiguration() throws InterruptedException {
        final CountDownLatch logging = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final LoggerContext context = new LoggerContext("AsyncLoggerConfigReconfigureInFlightTest");
        Thread logger = null;
        Thread reconfigurer = null;
        try {
            context.start(asyncRootToList());
            final Configuration previous = context.getConfiguration();
            final ListAppender list = previous.getAppender("List");
            // Holds the logging thread inside the LoggerConfig, before the event reaches the disruptor.
            previous.getRootLogger().addFilter(new AbstractFilter() {
                @Override
                public Result filter(final LogEvent event) {
                    logging.countDown();
                    try {
                        release.await(10, SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return Result.NEUTRAL;
                }
            });

            logger = new Thread(() -> context.getLogger("test").error("in flight"));
            logger.start();
            assertThat(logging.await(10, SECONDS)).isTrue();
            reconfigurer = new Thread(() -> context.setConfiguration(asyncRootToList()));
            reconfigurer.start();
            final Thread stopping = reconfigurer;
            await().until(() -> !stopping.isAlive() || isWaitingForLoggingThreads(stopping));
            release.countDown();
            logger.join(SECONDS.toMillis(10));
            reconfigurer.join(SECONDS.toMillis(10));

            assertThat(logger.isAlive()).isFalse();
            assertThat(reconfigurer.isAlive()).isFalse();
            assertThat(list.getEvents())
                    .extracting(event -> event.getMessage().getFormattedMessage())
                    .containsExactly("in flight");
        } finally {
            release.countDown();
            context.stop();
        }
    }

    private static Configuration asyncRootToList() {
        final ConfigurationBuilder<BuiltConfiguration> builder = ConfigurationBuilderFactory.newConfigurationBuilder();
        return builder.add(builder.newAppender("List", "List"))
                .add(builder.newAsyncRootLogger(Level.ERROR).add(builder.newAppenderRef("List")))
                .build(false);
    }

    private static boolean isWaitingForLoggingThreads(final Thread thread) {
        return Arrays.stream(thread.getStackTrace())
                .anyMatch(frame -> "waitForCompletion".equals(frame.getMethodName()));
    }
}
