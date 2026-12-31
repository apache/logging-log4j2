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

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Date;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;
import org.apache.logging.log4j.core.Layout;
import org.apache.logging.log4j.core.LifeCycle;
import org.apache.logging.log4j.core.LifeCycle2;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.ConfigurationFactoryData;
import org.apache.logging.log4j.core.appender.FileManager;
import org.apache.logging.log4j.core.appender.rolling.action.AbstractAction;
import org.apache.logging.log4j.core.appender.rolling.action.Action;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.internal.annotation.SuppressFBWarnings;
import org.apache.logging.log4j.core.util.Constants;
import org.apache.logging.log4j.core.util.FileUtils;
import org.apache.logging.log4j.core.util.Log4jThreadFactory;

/**
 * The Rolling File Manager.
 */
public class RollingFileManager extends FileManager {

    private static final int MAX_TRIES = 3;
    private static final int MIN_DURATION = 100;
    private static final long ASYNC_EXECUTOR_KEEP_ALIVE_MILLIS = 1000;
    private static final FileTime EPOCH = FileTime.fromMillis(0);

    protected long size;
    private long initialTime;
    private volatile PatternProcessor patternProcessor;
    private final Semaphore semaphore = new Semaphore(1);
    private final Log4jThreadFactory threadFactory = Log4jThreadFactory.createThreadFactory("RollingFileManager");
    private volatile TriggeringPolicy triggeringPolicy;
    private volatile RolloverStrategy rolloverStrategy;
    private volatile boolean renameEmptyFiles;
    private volatile boolean initialized;
    // Set when the synchronous action of a rollover fails: the active file still holds its events, so it must be
    // reopened for appending, whatever "append" says, until it is open again.
    private volatile boolean activeFileRetained;
    private volatile String fileName;
    private final boolean directWrite;
    private volatile int maxRandomDelay;
    private final CopyOnWriteArrayList<RolloverListener> rolloverListeners = new CopyOnWriteArrayList<>();

    /* This executor service schedules asynchronous rollover actions and ensures they are completed when the manager
    is stopped. Its thread is non-daemon, so it must time out when idle or it keeps the JVM running. */
    private final ScheduledExecutorService asyncExecutor = createAsyncExecutor(threadFactory);

    private static final AtomicReferenceFieldUpdater<RollingFileManager, TriggeringPolicy> triggeringPolicyUpdater =
            AtomicReferenceFieldUpdater.newUpdater(
                    RollingFileManager.class, TriggeringPolicy.class, "triggeringPolicy");

    private static final AtomicReferenceFieldUpdater<RollingFileManager, RolloverStrategy> rolloverStrategyUpdater =
            AtomicReferenceFieldUpdater.newUpdater(
                    RollingFileManager.class, RolloverStrategy.class, "rolloverStrategy");

    private static final AtomicReferenceFieldUpdater<RollingFileManager, PatternProcessor> patternProcessorUpdater =
            AtomicReferenceFieldUpdater.newUpdater(
                    RollingFileManager.class, PatternProcessor.class, "patternProcessor");

    @Deprecated
    protected RollingFileManager(
            final String fileName,
            final String pattern,
            final OutputStream os,
            final boolean append,
            final long size,
            final long initialTime,
            final TriggeringPolicy triggeringPolicy,
            final RolloverStrategy rolloverStrategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final int bufferSize,
            final boolean writeHeader) {
        this(
                fileName,
                pattern,
                os,
                append,
                size,
                initialTime,
                triggeringPolicy,
                rolloverStrategy,
                advertiseURI,
                layout,
                writeHeader,
                ByteBuffer.wrap(new byte[Constants.ENCODER_BYTE_BUFFER_SIZE]));
    }

    @Deprecated
    protected RollingFileManager(
            final String fileName,
            final String pattern,
            final OutputStream os,
            final boolean append,
            final long size,
            final long initialTime,
            final TriggeringPolicy triggeringPolicy,
            final RolloverStrategy rolloverStrategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final boolean writeHeader,
            final ByteBuffer buffer) {
        super(fileName != null ? fileName : pattern, os, append, false, advertiseURI, layout, writeHeader, buffer);
        this.size = size;
        this.initialTime = initialTime;
        this.triggeringPolicy = triggeringPolicy;
        this.rolloverStrategy = rolloverStrategy;
        this.patternProcessor = new PatternProcessor(pattern);
        this.patternProcessor.setPrevFileTime(initialTime);
        this.fileName = fileName;
        this.directWrite = rolloverStrategy instanceof DirectWriteRolloverStrategy;
    }

    @Deprecated
    protected RollingFileManager(
            final LoggerContext loggerContext,
            final String fileName,
            final String pattern,
            final OutputStream os,
            final boolean append,
            final boolean createOnDemand,
            final long size,
            final long initialTime,
            final TriggeringPolicy triggeringPolicy,
            final RolloverStrategy rolloverStrategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final boolean writeHeader,
            final ByteBuffer buffer) {
        super(
                loggerContext,
                fileName != null ? fileName : pattern,
                os,
                append,
                false,
                createOnDemand,
                advertiseURI,
                layout,
                writeHeader,
                buffer);
        this.size = size;
        this.initialTime = initialTime;
        this.triggeringPolicy = triggeringPolicy;
        this.rolloverStrategy = rolloverStrategy;
        this.patternProcessor = new PatternProcessor(pattern);
        this.patternProcessor.setPrevFileTime(initialTime);
        this.fileName = fileName;
        this.directWrite = rolloverStrategy instanceof DirectWriteRolloverStrategy;
    }

    /**
     * @since 2.9
     */
    protected RollingFileManager(
            final LoggerContext loggerContext,
            final String fileName,
            final String pattern,
            final OutputStream os,
            final boolean append,
            final boolean createOnDemand,
            final long size,
            final long initialTime,
            final TriggeringPolicy triggeringPolicy,
            final RolloverStrategy rolloverStrategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final String filePermissions,
            final String fileOwner,
            final String fileGroup,
            final boolean writeHeader,
            final ByteBuffer buffer) {
        super(
                loggerContext,
                fileName != null ? fileName : pattern,
                os,
                append,
                false,
                createOnDemand,
                advertiseURI,
                layout,
                filePermissions,
                fileOwner,
                fileGroup,
                writeHeader,
                buffer);
        this.size = size;
        this.initialTime = initialTime;
        this.patternProcessor = new PatternProcessor(pattern);
        this.patternProcessor.setPrevFileTime(initialTime);
        this.triggeringPolicy = triggeringPolicy;
        this.rolloverStrategy = rolloverStrategy;
        this.fileName = fileName;
        this.directWrite = rolloverStrategy instanceof DirectFileRolloverStrategy;
        initializeCompressionLevel(rolloverStrategy);
    }

    @SuppressFBWarnings(
            value = "PATH_TRAVERSAL_IN",
            justification = "The name of the accessed files is based on a configuration value.")
    public void initialize() {

        if (!initialized) {
            LOGGER.debug("Initializing triggering policy {}", triggeringPolicy);
            initialized = true;
            // LOG4J2-2981 - set the file size before initializing the triggering policy.
            if (directWrite) {
                // LOG4J2-2485: Initialize size from the most recently written file.
                final File file = new File(getFileName());
                if (file.exists()) {
                    size = file.length();
                } else {
                    ((DirectFileRolloverStrategy) rolloverStrategy).clearCurrentFileName();
                }
            }
            triggeringPolicy.initialize(this);
            if (triggeringPolicy instanceof LifeCycle) {
                ((LifeCycle) triggeringPolicy).start();
            }
            if (directWrite) {
                // LOG4J2-2485: Initialize size from the most recently written file.
                final File file = new File(getFileName());
                if (file.exists()) {
                    size = file.length();
                } else {
                    ((DirectFileRolloverStrategy) rolloverStrategy).clearCurrentFileName();
                }
            }
        }
    }

    /**
     * Returns a RollingFileManager.
     * @param fileName The file name.
     * @param pattern The pattern for rolling file.
     * @param append true if the file should be appended to.
     * @param bufferedIO true if data should be buffered.
     * @param policy The TriggeringPolicy.
     * @param strategy The RolloverStrategy.
     * @param advertiseURI the URI to use when advertising the file
     * @param layout The Layout.
     * @param bufferSize buffer size to use if bufferedIO is true
     * @param immediateFlush flush on every write or not
     * @param createOnDemand true if you want to lazy-create the file (a.k.a. on-demand.)
     * @param filePermissions File permissions
     * @param fileOwner File owner
     * @param fileGroup File group
     * @param configuration The configuration.
     * @return A RollingFileManager.
     */
    public static RollingFileManager getFileManager(
            final String fileName,
            final String pattern,
            final boolean append,
            final boolean bufferedIO,
            final TriggeringPolicy policy,
            final RolloverStrategy strategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final int bufferSize,
            final boolean immediateFlush,
            final boolean createOnDemand,
            final String filePermissions,
            final String fileOwner,
            final String fileGroup,
            final Configuration configuration) {
        return getFileManager(
                fileName,
                pattern,
                append,
                bufferedIO,
                policy,
                strategy,
                advertiseURI,
                layout,
                bufferSize,
                createOnDemand,
                filePermissions,
                fileOwner,
                fileGroup,
                0,
                configuration);
    }

    /**
     * Returns a RollingFileManager.
     * @param fileName The file name.
     * @param pattern The pattern for rolling file.
     * @param append true if the file should be appended to.
     * @param bufferedIO true if data should be buffered.
     * @param policy The TriggeringPolicy.
     * @param strategy The RolloverStrategy.
     * @param advertiseURI the URI to use when advertising the file
     * @param layout The Layout.
     * @param bufferSize buffer size to use if bufferedIO is true
     * @param createOnDemand true if you want to lazy-create the file (a.k.a. on-demand.)
     * @param filePermissions File permissions
     * @param fileOwner File owner
     * @param fileGroup File group
     * @param maxRandomDelay maximum random delay in seconds before executing the asynchronous rollover action chain
     * @param configuration The configuration.
     * @return A RollingFileManager.
     * @since 2.27.0
     */
    public static RollingFileManager getFileManager(
            final String fileName,
            final String pattern,
            final boolean append,
            final boolean bufferedIO,
            final TriggeringPolicy policy,
            final RolloverStrategy strategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final int bufferSize,
            final boolean createOnDemand,
            final String filePermissions,
            final String fileOwner,
            final String fileGroup,
            final int maxRandomDelay,
            final Configuration configuration) {
        if (strategy instanceof DirectWriteRolloverStrategy && fileName != null) {
            LOGGER.error("The fileName attribute must not be specified with the DirectWriteRolloverStrategy");
            return null;
        }
        String actualName = fileName == null ? pattern : fileName;
        int actualBufferSize = bufferedIO ? bufferSize : Constants.ENCODER_BYTE_BUFFER_SIZE;
        return narrow(
                RollingFileManager.class,
                getManager(
                        actualName,
                        (name, data) -> {
                            long size = 0;
                            File file = null;
                            if (fileName != null) {
                                file = new File(fileName);

                                if (!createOnDemand) {
                                    try {
                                        FileUtils.makeParentDirs(file);
                                        final boolean created = file.createNewFile();
                                        LOGGER.trace("New file '{}' created = {}", name, created);
                                    } catch (final IOException ioe) {
                                        LOGGER.error("Unable to create file {}", name, ioe);
                                        return null;
                                    }
                                }

                                size = append ? file.length() : 0;
                            }

                            try {
                                final ByteBuffer buffer = ByteBuffer.allocate(actualBufferSize);
                                final OutputStream os = createOnDemand || fileName == null
                                        ? null
                                        : new FileOutputStream(fileName, append);
                                // LOG4J2-531 create file first so time has valid value.
                                final long initialTime = file == null || !file.exists() ? 0 : initialFileTime(file);
                                final boolean writeHeader = file != null && file.exists() && file.length() == 0;

                                final RollingFileManager rm = new RollingFileManager(
                                        data.getLoggerContext(),
                                        fileName,
                                        data.getPattern(),
                                        os,
                                        append,
                                        createOnDemand,
                                        size,
                                        initialTime,
                                        data.getTriggeringPolicy(),
                                        data.getRolloverStrategy(),
                                        advertiseURI,
                                        layout,
                                        filePermissions,
                                        fileOwner,
                                        fileGroup,
                                        writeHeader,
                                        buffer);
                                rm.setMaxRandomDelay(data.getMaxRandomDelay());
                                if (os != null && rm.isAttributeViewEnabled()) {
                                    rm.defineAttributeView(file.toPath());
                                }

                                return rm;
                            } catch (final IOException ex) {
                                LOGGER.error("RollingFileManager ({}): {}", name, ex.getMessage(), ex);
                            }
                            return null;
                        },
                        new FactoryData(pattern, policy, strategy, maxRandomDelay, configuration)));
    }

    /**
     * Add a RolloverListener.
     * @param listener The RolloverListener.
     */
    public void addRolloverListener(final RolloverListener listener) {
        rolloverListeners.add(listener);
    }

    /**
     * Remove a RolloverListener.
     * @param listener The RolloverListener.
     */
    public void removeRolloverListener(final RolloverListener listener) {
        rolloverListeners.remove(listener);
    }

    /**
     * Returns the name of the File being managed.
     * @return The name of the File being managed.
     */
    @Override
    public String getFileName() {
        if (directWrite) {
            fileName = ((DirectFileRolloverStrategy) rolloverStrategy).getCurrentFileName(this);
        }
        return fileName;
    }

    @Override
    protected void createParentDir(File file) {
        try {
            FileUtils.makeParentDirs(file);
        } catch (IOException e) {
            LOGGER.error("Unable to create parent directories for file {}", file, e);
        }
    }

    public boolean isDirectWrite() {
        return directWrite;
    }

    public FileExtension getFileExtension() {
        return patternProcessor.getFileExtension();
    }

    // override to make visible for unit tests
    @Override
    protected synchronized void write(
            final byte[] bytes, final int offset, final int length, final boolean immediateFlush) {
        super.write(bytes, offset, length, immediateFlush);
    }

    @Override
    protected synchronized void writeToDestination(final byte[] bytes, final int offset, final int length) {
        size += length;
        super.writeToDestination(bytes, offset, length);
    }

    public boolean isRenameEmptyFiles() {
        return renameEmptyFiles;
    }

    /**
     * Returns the maximum random delay in seconds before the asynchronous rollover action chain is executed.
     *
     * @return the maximum random delay in seconds.
     * @since 2.27.0
     */
    public int getMaxRandomDelay() {
        return maxRandomDelay;
    }

    /**
     * Sets the maximum random delay in seconds before the asynchronous rollover action chain is executed.
     *
     * @param maxRandomDelay the maximum random delay in seconds.
     * @since 2.27.0
     */
    public void setMaxRandomDelay(final int maxRandomDelay) {
        this.maxRandomDelay = Math.max(0, maxRandomDelay);
    }

    public void setRenameEmptyFiles(final boolean renameEmptyFiles) {
        this.renameEmptyFiles = renameEmptyFiles;
    }

    /**
     * Returns the current size of the file.
     * @return The size of the file in bytes.
     */
    public long getFileSize() {
        return size + byteBuffer.position();
    }

    /**
     * Returns the time the file was created.
     * @return The time the file was created.
     */
    public long getFileTime() {
        return initialTime;
    }

    /**
     * Determines if a rollover should occur.
     * @param event The LogEvent.
     */
    public synchronized void checkRollover(final LogEvent event) {
        if (triggeringPolicy.isTriggeringEvent(event)) {
            rollover();
        }
    }

    @Override
    public boolean releaseSub(final long timeout, final TimeUnit timeUnit) {
        LOGGER.debug("Shutting down RollingFileManager {}", getName());
        boolean stopped = true;
        if (triggeringPolicy instanceof LifeCycle2) {
            stopped &= ((LifeCycle2) triggeringPolicy).stop(timeout, timeUnit);
        } else if (triggeringPolicy instanceof LifeCycle) {
            ((LifeCycle) triggeringPolicy).stop();
            stopped &= true;
        }
        final boolean status = super.releaseSub(timeout, timeUnit) && stopped;
        asyncExecutor.shutdown();
        try {
            // Allow at least the minimum interval to pass so async actions can complete.
            final long millis = timeUnit.toMillis(timeout);
            final long waitInterval = MIN_DURATION < millis ? millis : MIN_DURATION;

            for (int count = 1; count <= MAX_TRIES && !asyncExecutor.isTerminated(); ++count) {
                asyncExecutor.awaitTermination(waitInterval * count, TimeUnit.MILLISECONDS);
            }
            if (asyncExecutor.isTerminated()) {
                LOGGER.debug("All asynchronous threads have terminated");
            } else {
                asyncExecutor.shutdownNow();
                try {
                    asyncExecutor.awaitTermination(timeout, timeUnit);
                    if (asyncExecutor.isTerminated()) {
                        LOGGER.debug("All asynchronous threads have terminated");
                    } else {
                        LOGGER.debug(
                                "RollingFileManager shutting down but some asynchronous services may not have completed");
                    }
                } catch (final InterruptedException inner) {
                    LOGGER.warn("RollingFileManager stopped but some asynchronous services may not have completed.");
                }
            }
        } catch (final InterruptedException ie) {
            asyncExecutor.shutdownNow();
            try {
                asyncExecutor.awaitTermination(timeout, timeUnit);
                if (asyncExecutor.isTerminated()) {
                    LOGGER.debug("All asynchronous threads have terminated");
                }
            } catch (final InterruptedException inner) {
                LOGGER.warn("RollingFileManager stopped but some asynchronous services may not have completed.");
            }
            // Preserve interrupt status
            Thread.currentThread().interrupt();
        }
        LOGGER.debug("RollingFileManager shutdown completed with status {}", status);
        return status;
    }

    public synchronized void rollover(final Date prevFileTime, final Date prevRollTime) {
        LOGGER.debug("Rollover PrevFileTime: {}, PrevRollTime: {}", prevFileTime.getTime(), prevRollTime.getTime());
        getPatternProcessor().setPrevFileTime(prevFileTime.getTime());
        getPatternProcessor().setCurrentFileTime(prevRollTime.getTime());
        rollover();
    }

    public synchronized void rollover() {
        if (!hasOutputStream() && !isCreateOnDemand() && !isDirectWrite()) {
            return;
        }
        final String currentFileName = fileName;
        if (rolloverListeners.size() > 0) {
            for (RolloverListener listener : rolloverListeners) {
                try {
                    listener.rolloverTriggered(currentFileName);
                } catch (Exception ex) {
                    LOGGER.warn(
                            "Rollover Listener {} failed with {}: {}",
                            listener.getClass().getSimpleName(),
                            ex.getClass().getName(),
                            ex.getMessage());
                }
            }
        }

        final boolean interrupted = Thread.interrupted(); // clear interrupted state
        try {
            if (interrupted) {
                LOGGER.warn("RollingFileManager cleared thread interrupted state, continue to rollover");
            }

            if (rollover(rolloverStrategy)) {
                try {
                    size = 0;
                    initialTime = System.currentTimeMillis();
                    createFileAfterRollover();
                } catch (final IOException e) {
                    logError("Failed to create file after rollover", e);
                }
            }
        } finally {
            if (interrupted) { // restore interrupted state
                Thread.currentThread().interrupt();
            }
        }
        if (rolloverListeners.size() > 0) {
            for (RolloverListener listener : rolloverListeners) {
                try {
                    listener.rolloverComplete(currentFileName);
                } catch (Exception ex) {
                    LOGGER.warn(
                            "Rollover Listener {} failed with {}: {}",
                            listener.getClass().getSimpleName(),
                            ex.getClass().getName(),
                            ex.getMessage());
                }
            }
        }
    }

    protected void createFileAfterRollover() throws IOException {
        setOutputStream(createOutputStream());
    }

    @Override
    @SuppressFBWarnings(
            value = "PATH_TRAVERSAL_IN",
            justification = "The name of the accessed files is based on a configuration value.")
    protected OutputStream createOutputStream() throws IOException {
        final File file = new File(getFileName());
        final OutputStream stream;
        if (activeFileRetained && file.length() > 0) {
            stream = new FileOutputStream(file, true);
            defineAttributeView(file.toPath());
        } else {
            stream = super.createOutputStream();
        }
        activeFileReopened();
        return stream;
    }

    boolean isActiveFileRetained() {
        return activeFileRetained;
    }

    void activeFileReopened() {
        activeFileRetained = false;
    }

    /**
     * Returns the pattern processor.
     * @return The PatternProcessor.
     */
    public PatternProcessor getPatternProcessor() {
        return patternProcessor;
    }

    public void setTriggeringPolicy(final TriggeringPolicy triggeringPolicy) {
        triggeringPolicy.initialize(this);
        final TriggeringPolicy policy = this.triggeringPolicy;
        int count = 0;
        boolean policyUpdated = false;
        do {
            ++count;
        } while (!(policyUpdated = triggeringPolicyUpdater.compareAndSet(this, this.triggeringPolicy, triggeringPolicy))
                && count < MAX_TRIES);
        if (policyUpdated) {
            if (triggeringPolicy instanceof LifeCycle) {
                ((LifeCycle) triggeringPolicy).start();
            }
            if (policy instanceof LifeCycle) {
                ((LifeCycle) policy).stop();
            }
        } else if (triggeringPolicy instanceof LifeCycle) {
            ((LifeCycle) triggeringPolicy).stop();
        }
    }

    public void setRolloverStrategy(final RolloverStrategy rolloverStrategy) {
        rolloverStrategyUpdater.compareAndSet(this, this.rolloverStrategy, rolloverStrategy);
    }

    public void setPatternProcessor(final PatternProcessor patternProcessor) {
        if (patternProcessorUpdater.compareAndSet(this, this.patternProcessor, patternProcessor)) {
            initializeCompressionLevel(rolloverStrategy);
        }
    }

    private void initializeCompressionLevel(final RolloverStrategy strategy) {
        if (strategy instanceof AbstractRolloverStrategy) {
            ((AbstractRolloverStrategy) strategy).initializeCompressionLevel(patternProcessor.getFileExtension());
        }
    }

    /**
     * Returns the triggering policy.
     * @param <T> TriggeringPolicy type
     * @return The TriggeringPolicy
     */
    @SuppressWarnings("unchecked")
    public <T extends TriggeringPolicy> T getTriggeringPolicy() {
        // TODO We could parameterize this class with a TriggeringPolicy instead of type casting here.
        return (T) this.triggeringPolicy;
    }

    /**
     * Package-private access for tests only.
     *
     * @return The semaphore that controls access to the rollover operation.
     */
    Semaphore getSemaphore() {
        return semaphore;
    }

    /**
     * Returns the rollover strategy.
     * @return The RolloverStrategy
     */
    public RolloverStrategy getRolloverStrategy() {
        return this.rolloverStrategy;
    }

    private boolean rollover(final RolloverStrategy strategy) {

        boolean outputStreamClosed = false;
        try {
            // Block until the asynchronous operation is completed.
            semaphore.acquire();
        } catch (final InterruptedException e) {
            logError("Thread interrupted while attempting to check rollover", e);
            return outputStreamClosed;
        }

        boolean asyncActionStarted = true;

        try {
            final RolloverDescription descriptor = strategy.rollover(this);
            if (descriptor != null) {
                writeFooter();
                closeOutputStream();
                outputStreamClosed = true;
                boolean syncActionSuccess = true;
                if (descriptor.getSynchronous() != null) {
                    LOGGER.debug("RollingFileManager executing synchronous {}", descriptor.getSynchronous());
                    try {
                        syncActionSuccess = descriptor.getSynchronous().execute();
                    } catch (final Exception ex) {
                        syncActionSuccess = false;
                        logError("Caught error in synchronous task", ex);
                    }
                }

                activeFileRetained = !syncActionSuccess;

                if (syncActionSuccess && descriptor.getAsynchronous() != null) {
                    final long delayMillis = getAsyncActionDelayMillis();
                    LOGGER.debug(
                            "RollingFileManager executing async {} with delay {} ms",
                            descriptor.getAsynchronous(),
                            delayMillis);
                    asyncExecutor.schedule(
                            new AsyncAction(descriptor.getAsynchronous(), this), delayMillis, TimeUnit.MILLISECONDS);
                    asyncActionStarted = false;
                }
            }
            return outputStreamClosed;
        } finally {
            if (asyncActionStarted) {
                semaphore.release();
            }
        }
    }

    private static ScheduledExecutorService createAsyncExecutor(final ThreadFactory threadFactory) {
        final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(0, threadFactory);
        executor.setKeepAliveTime(ASYNC_EXECUTOR_KEEP_ALIVE_MILLIS, TimeUnit.MILLISECONDS);
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    long getAsyncActionDelayMillis() {
        final int maxRandomDelayCopy = maxRandomDelay;
        return maxRandomDelayCopy > 0
                ? ThreadLocalRandom.current().nextLong(TimeUnit.SECONDS.toMillis(maxRandomDelayCopy) + 1)
                : 0;
    }

    /**
     * Performs actions asynchronously.
     */
    private static class AsyncAction extends AbstractAction {

        private final Action action;
        private final RollingFileManager manager;

        /**
         * Constructor.
         * @param act The action to perform.
         * @param manager The manager.
         */
        public AsyncAction(final Action act, final RollingFileManager manager) {
            this.action = act;
            this.manager = manager;
        }

        /**
         * Executes an action.
         *
         * @return true if action was successful.  A return value of false will cause
         *         the rollover to be aborted if possible.
         * @throws java.io.IOException if IO error, a thrown exception will cause the rollover
         *                             to be aborted if possible.
         */
        @Override
        public boolean execute() throws IOException {
            try {
                return action.execute();
            } finally {
                manager.semaphore.release();
            }
        }

        /**
         * Cancels the action if not already initialized or waits till completion.
         */
        @Override
        public void close() {
            action.close();
        }

        /**
         * Determines if action has been completed.
         *
         * @return true if action is complete.
         */
        @Override
        public boolean isComplete() {
            return action.isComplete();
        }

        @Override
        public String toString() {
            final StringBuilder builder = new StringBuilder();
            builder.append(super.toString());
            builder.append("[action=");
            builder.append(action);
            builder.append(", manager=");
            builder.append(manager);
            builder.append(", isComplete()=");
            builder.append(isComplete());
            builder.append(", isInterrupted()=");
            builder.append(isInterrupted());
            builder.append("]");
            return builder.toString();
        }
    }

    /**
     * Factory data.
     *
     * <p>This is also used by {@link RollingRandomAccessFileManager}.</p>
     */
    static class FactoryData extends ConfigurationFactoryData {
        private final String pattern;
        private final TriggeringPolicy policy;
        private final RolloverStrategy strategy;
        private final int maxRandomDelay;

        /**
         * Creates the data for the factory.
         * @param pattern The pattern.
         * @param configuration The configuration
         */
        public FactoryData(
                final String pattern,
                final TriggeringPolicy policy,
                final RolloverStrategy strategy,
                final Configuration configuration) {
            this(pattern, policy, strategy, 0, configuration);
        }

        public FactoryData(
                final String pattern,
                final TriggeringPolicy policy,
                final RolloverStrategy strategy,
                final int maxRandomDelay,
                final Configuration configuration) {
            super(configuration);
            this.pattern = pattern;
            this.policy = policy;
            this.strategy = strategy;
            this.maxRandomDelay = maxRandomDelay;
        }

        public TriggeringPolicy getTriggeringPolicy() {
            return this.policy;
        }

        public RolloverStrategy getRolloverStrategy() {
            return this.strategy;
        }

        public String getPattern() {
            return pattern;
        }

        public int getMaxRandomDelay() {
            return maxRandomDelay;
        }
    }

    /**
     * Updates the RollingFileManager's data during a reconfiguration. This method should be considered private.
     * It is not thread safe and calling it outside of a reconfiguration may lead to errors. This method may be
     * made protected in a future release.
     * @param data The data to update.
     */
    @Override
    public void updateData(final Object data) {
        final FactoryData factoryData = (FactoryData) data;
        setRolloverStrategy(factoryData.getRolloverStrategy());
        setPatternProcessor(new PatternProcessor(factoryData.getPattern(), getPatternProcessor()));
        setTriggeringPolicy(factoryData.getTriggeringPolicy());
        setMaxRandomDelay(factoryData.getMaxRandomDelay());
    }

    static long initialFileTime(final File file) {
        final Path path = file.toPath();
        if (Files.exists(path)) {
            try {
                final BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
                final FileTime fileTime = attrs.creationTime();
                if (fileTime.compareTo(EPOCH) > 0) {
                    LOGGER.debug("Returning file creation time for {}", file.getAbsolutePath());

                    return alignMillisToSecond(fileTime.toMillis());
                }
                LOGGER.info("Unable to obtain file creation time for {}", file.getAbsolutePath());
            } catch (final Exception ex) {
                LOGGER.info(
                        "Unable to calculate file creation time for {}: {}", file.getAbsolutePath(), ex.getMessage());
            }
        }

        return alignMillisToSecond(file.lastModified());
    }

    /**
     * @see <a href="https://github.com/apache/logging-log4j2/issues/3068">Issue #3068</a>
     */
    static long alignMillisToSecond(long millis) {
        return Math.round(millis / 1000d) * 1000;
    }
}
