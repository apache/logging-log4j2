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
package org.apache.logging.log4j.core.appender;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.test.appender.ListAppender;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * An {@code AsyncAppender} that feeds another one must be stopped first, or the events it still holds are lost.
 */
class AsyncAppenderStopOrderTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"A1, A2", "A2, A1"})
    void deliversQueuedEventsThroughChainedAsyncAppenders(final String upstream, final String downstream)
            throws InterruptedException {
        final CountDownLatch dispatching = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final LoggerContext context = new LoggerContext("AsyncAppenderStopOrderTest");
        final Thread stopper = new Thread(context::stop);
        try {
            context.start(chain(upstream, downstream));
            final Configuration configuration = context.getConfiguration();
            final ListAppender list = configuration.getAppender("List");
            final AsyncAppender target = configuration.getAppender(downstream);
            // Holds the upstream dispatcher just before it hands the event to the downstream appender.
            target.addFilter(blockingFilter(dispatching, release));

            context.getLogger("test").error("queued");
            assertThat(dispatching.await(10, SECONDS)).isTrue();
            stopper.start();
            await().until(() -> !target.isStarted() || isJoiningDispatcher(stopper));
            release.countDown();
            stopper.join(SECONDS.toMillis(10));

            assertThat(stopper.isAlive()).isFalse();
            assertThat(list.getEvents())
                    .extracting(event -> event.getMessage().getFormattedMessage())
                    .containsExactly("queued");
        } finally {
            release.countDown();
            context.stop();
        }
    }

    private static Configuration chain(final String upstream, final String downstream) {
        final ConfigurationBuilder<BuiltConfiguration> builder = ConfigurationBuilderFactory.newConfigurationBuilder();
        return builder.add(builder.newAppender("List", "List"))
                .add(builder.newAppender(downstream, "Async").addComponent(builder.newAppenderRef("List")))
                .add(builder.newAppender(upstream, "Async").addComponent(builder.newAppenderRef(downstream)))
                .add(builder.newRootLogger(Level.ERROR).add(builder.newAppenderRef(upstream)))
                .build(false);
    }

    private static Filter blockingFilter(final CountDownLatch entered, final CountDownLatch release) {
        return new AbstractFilter() {
            @Override
            public Result filter(final LogEvent event) {
                entered.countDown();
                try {
                    release.await(10, SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Result.NEUTRAL;
            }
        };
    }

    private static boolean isJoiningDispatcher(final Thread thread) {
        return Arrays.stream(thread.getStackTrace())
                .anyMatch(frame -> frame.getClassName().endsWith(".AsyncAppenderEventDispatcher")
                        && "stop".equals(frame.getMethodName()));
    }
}
