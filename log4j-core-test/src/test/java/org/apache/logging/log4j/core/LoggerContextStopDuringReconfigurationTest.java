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
package org.apache.logging.log4j.core;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.apache.logging.log4j.core.config.Reconfigurable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A configuration that is parsed while its context is being stopped must not be started, because nothing would ever
 * stop it.
 */
class LoggerContextStopDuringReconfigurationTest {

    private static final long TIMEOUT_SECONDS = 10;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Configuration newConfiguration = new DefaultConfiguration();

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void discardsConfigurationParsedWhileTheContextWasStopped() throws Exception {
        final LoggerContext context = new LoggerContext("stoppedDuringParsing");
        context.start(new DefaultConfiguration());
        final CountDownLatch parsing = new CountDownLatch(1);
        final CountDownLatch stopped = new CountDownLatch(1);
        final Reconfigurable slowParser = () -> {
            parsing.countDown();
            await(stopped);
            return newConfiguration;
        };
        try {
            final Future<?> reconfiguration = executor.submit(() -> context.onChange(slowParser));
            await(parsing);
            context.stop();
            stopped.countDown();
            reconfiguration.get(TIMEOUT_SECONDS, SECONDS);

            assertDiscarded(context);
        } finally {
            stopped.countDown();
            newConfiguration.stop();
        }
    }

    @Test
    void discardsConfigurationParsedBeforeTheContextReachedStopped() throws Exception {
        final CountDownLatch stopping = new CountDownLatch(1);
        final CountDownLatch finishStop = new CountDownLatch(1);
        // `stop()` releases the configuration lock before it publishes the STOPPED state.
        final LoggerContext context = new LoggerContext("stoppingDuringParsing") {
            @Override
            protected void setStopped() {
                stopping.countDown();
                LoggerContextStopDuringReconfigurationTest.await(finishStop);
                super.setStopped();
            }
        };
        context.start(new DefaultConfiguration());
        try {
            final Future<?> stop = executor.submit(() -> context.stop());
            await(stopping);
            executor.submit(() -> context.onChange(() -> newConfiguration)).get(TIMEOUT_SECONDS, SECONDS);
            finishStop.countDown();
            stop.get(TIMEOUT_SECONDS, SECONDS);

            assertDiscarded(context);
        } finally {
            finishStop.countDown();
            newConfiguration.stop();
        }
    }

    private void assertDiscarded(final LoggerContext context) {
        assertThat(context.isStopped()).isTrue();
        assertThat(context.getConfiguration()).isInstanceOf(NullConfiguration.class);
        assertThat(newConfiguration.getState()).isEqualTo(LifeCycle.State.INITIALIZING);
    }

    private static void await(final CountDownLatch latch) {
        try {
            assertThat(latch.await(TIMEOUT_SECONDS, SECONDS)).isTrue();
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
