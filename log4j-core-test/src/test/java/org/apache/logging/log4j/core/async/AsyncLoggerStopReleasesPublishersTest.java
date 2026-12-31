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
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.builder.api.RootLoggerComponentBuilder;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;
import org.apache.logging.log4j.core.test.junit.Tags;
import org.apache.logging.log4j.test.junit.SetTestProperty;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Stops a context that times out while its ring buffer is full and more than one thread waits for a free slot.
 */
@SetTestProperty(key = "log4j2.asyncLoggerSynchronizeEnqueueWhenQueueFull", value = "false")
@SetTestProperty(key = "log4j2.asyncLoggerConfigSynchronizeEnqueueWhenQueueFull", value = "false")
@SetTestProperty(
        key = "log4j2.asyncQueueFullPolicy",
        value = "org.apache.logging.log4j.core.async.AsyncLoggerStopReleasesPublishersTest$MeetingPolicy")
@Tag(Tags.ASYNC_LOGGERS)
class AsyncLoggerStopReleasesPublishersTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @Test
    void asyncLoggerPublishersReturnAfterStopTimesOut() throws Exception {
        assertThat(DisruptorUtil.ASYNC_LOGGER_SYNCHRONIZE_ENQUEUE_WHEN_QUEUE_FULL)
                .isFalse();
        assertPublishersReturnAfterStopTimesOut(
                new AsyncLoggerContext("asyncLoggers"),
                builder -> builder.newRootLogger(Level.INFO),
                DisruptorUtil.calculateRingBufferSize("AsyncLogger.RingBufferSize"));
    }

    @Test
    void asyncLoggerConfigPublishersReturnAfterStopTimesOut() throws Exception {
        assertThat(DisruptorUtil.ASYNC_CONFIG_SYNCHRONIZE_ENQUEUE_WHEN_QUEUE_FULL)
                .isFalse();
        assertPublishersReturnAfterStopTimesOut(
                new LoggerContext("asyncLoggerConfig"),
                builder -> builder.newAsyncRootLogger(Level.INFO),
                DisruptorUtil.calculateRingBufferSize("AsyncLoggerConfig.RingBufferSize"));
    }

    /**
     * Lets both publishers find the ring buffer full before either of them claims a slot.
     */
    public static final class MeetingPolicy implements AsyncQueueFullPolicy {
        private final CyclicBarrier publishers = new CyclicBarrier(2);

        @Override
        public EventRoute getRoute(final long backgroundThreadId, final Level level) {
            try {
                publishers.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS);
            } catch (final InterruptedException | BrokenBarrierException | TimeoutException e) {
                throw new IllegalStateException(e);
            }
            return EventRoute.ENQUEUE;
        }
    }

    private interface RootLoggerFactory {
        RootLoggerComponentBuilder create(ConfigurationBuilder<BuiltConfiguration> builder);
    }

    private static void assertPublishersReturnAfterStopTimesOut(
            final LoggerContext context, final RootLoggerFactory rootLogger, final int ringBufferSize)
            throws Exception {
        final CountDownLatch appending = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final List<Thread> publishers = new ArrayList<>();
        final Thread stopper = new Thread(() -> context.stop(1, TimeUnit.MILLISECONDS), "stopper");
        try {
            final ConfigurationBuilder<BuiltConfiguration> builder =
                    ConfigurationBuilderFactory.newConfigurationBuilder();
            context.start(builder.add(rootLogger.create(builder)).build(false));
            addBlockingAppender(context, appending, release);
            final Logger logger = context.getRootLogger();

            // The consumer takes a batch of one event and gets stuck on it, then the ring buffer fills up
            logger.info("first");
            assertThat(appending.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS)).isTrue();
            for (int i = 1; i < ringBufferSize; i++) {
                logger.info("filler {}", i);
            }
            // Without the queue-full lock both publishers wait inside the Disruptor
            for (int i = 0; i < 2; i++) {
                final Thread publisher = new Thread(() -> logger.info("waiting for a slot"), "publisher-" + i);
                publisher.setDaemon(true);
                publisher.start();
                publishers.add(publisher);
            }
            for (final Thread publisher : publishers) {
                awaitStackFrame(publisher, "MultiProducerSequencer", "next");
            }
            // The stop times out, halts the consumer and then waits for the pending log calls
            stopper.setDaemon(true);
            stopper.start();
            awaitStackFrame(stopper, "AwaitCompletionReliabilityStrategy", "waitForCompletion");

            release.countDown();

            for (final Thread publisher : publishers) {
                publisher.join(TIMEOUT.toMillis() / 2);
                assertThat(publisher.isAlive())
                        .as("%s is still waiting for a slot", publisher.getName())
                        .isFalse();
            }
            stopper.join(TIMEOUT.toMillis());
            assertThat(stopper.isAlive()).isFalse();
        } finally {
            release.countDown();
        }
    }

    private static void addBlockingAppender(
            final LoggerContext context, final CountDownLatch appending, final CountDownLatch release) {
        final Configuration configuration = context.getConfiguration();
        final AbstractAppender appender = new AbstractAppender("Blocking", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                appending.countDown();
                try {
                    release.await();
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        appender.start();
        configuration.addAppender(appender);
        configuration.getRootLogger().addAppender(appender, null, null);
        context.updateLoggers();
    }

    private static void awaitStackFrame(final Thread thread, final String simpleClassName, final String methodName) {
        final String frame = simpleClassName + "." + methodName;
        await(thread.getName() + " reaches " + frame).atMost(TIMEOUT).untilAsserted(() -> assertThat(
                        thread.getStackTrace())
                .extracting(element -> element.getClassName() + "." + element.getMethodName())
                .anyMatch(name -> name.endsWith("." + frame)));
    }
}
