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
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.io.Serializable;
import java.nio.ByteBuffer;
import java.nio.file.Paths;
import org.apache.logging.log4j.core.Layout;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AppenderLoggingException;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.internal.annotation.SuppressFBWarnings;
import org.apache.logging.log4j.core.util.FileUtils;
import org.apache.logging.log4j.core.util.NullOutputStream;

/**
 * Extends RollingFileManager but instead of using a buffered output stream, this class uses a {@code ByteBuffer} and a
 * {@code RandomAccessFile} to do the I/O.
 */
public class RollingRandomAccessFileManager extends RollingFileManager {
    /**
     * The default buffer size.
     */
    public static final int DEFAULT_BUFFER_SIZE = 256 * 1024;

    /**
     * The file, or {@code null} if it is not open yet.
     */
    private RandomAccessFile randomAccessFile;

    /**
     * {@code true}, if the next time the file is opened, its previous content must be discarded.
     */
    private boolean truncateOnOpen;

    @Deprecated
    public RollingRandomAccessFileManager(
            final LoggerContext loggerContext,
            final RandomAccessFile raf,
            final String fileName,
            final String pattern,
            final OutputStream os,
            final boolean append,
            final boolean immediateFlush,
            final int bufferSize,
            final long size,
            final long time,
            final TriggeringPolicy policy,
            final RolloverStrategy strategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final boolean writeHeader) {
        this(
                loggerContext,
                raf,
                fileName,
                pattern,
                os,
                append,
                immediateFlush,
                bufferSize,
                size,
                time,
                policy,
                strategy,
                advertiseURI,
                layout,
                null,
                null,
                null,
                writeHeader);
    }

    /**
     * @since 2.8.3
     */
    public RollingRandomAccessFileManager(
            final LoggerContext loggerContext,
            final RandomAccessFile raf,
            final String fileName,
            final String pattern,
            final OutputStream os,
            final boolean append,
            final boolean immediateFlush,
            final int bufferSize,
            final long size,
            final long initialTime,
            final TriggeringPolicy policy,
            final RolloverStrategy strategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final String filePermissions,
            final String fileOwner,
            final String fileGroup,
            final boolean writeHeader) {
        super(
                loggerContext,
                fileName,
                pattern,
                os,
                append,
                false,
                size,
                initialTime,
                policy,
                strategy,
                advertiseURI,
                layout,
                filePermissions,
                fileOwner,
                fileGroup,
                writeHeader,
                ByteBuffer.wrap(new byte[bufferSize]));
        this.randomAccessFile = raf;
        writeHeader();
    }

    /**
     * Writes the layout's header to the file if it exists.
     */
    private void writeHeader() {
        if (layout == null) {
            return;
        }
        final byte[] header = layout.getHeader();
        if (header == null) {
            return;
        }
        try {
            if (randomAccessFile != null && randomAccessFile.length() == 0) {
                // write to the file, not to the buffer: the buffer may not be empty
                randomAccessFile.write(header, 0, header.length);
            }
        } catch (final IOException e) {
            logError("Unable to write header", e);
        }
    }

    public static RollingRandomAccessFileManager getRollingRandomAccessFileManager(
            final String fileName,
            final String filePattern,
            final boolean append,
            final boolean immediateFlush,
            final int bufferSize,
            final TriggeringPolicy policy,
            final RolloverStrategy strategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final String filePermissions,
            final String fileOwner,
            final String fileGroup,
            final Configuration configuration) {
        return getRollingRandomAccessFileManager(
                fileName,
                filePattern,
                append,
                immediateFlush,
                bufferSize,
                policy,
                strategy,
                advertiseURI,
                layout,
                filePermissions,
                fileOwner,
                fileGroup,
                0,
                false,
                configuration);
    }

    /**
     * @param createOnDemand if {@code true}, the file and its parent directories are only created on the first write.
     * @since 2.27.0
     */
    public static RollingRandomAccessFileManager getRollingRandomAccessFileManager(
            final String fileName,
            final String filePattern,
            final boolean append,
            final boolean immediateFlush,
            final int bufferSize,
            final TriggeringPolicy policy,
            final RolloverStrategy strategy,
            final String advertiseURI,
            final Layout<? extends Serializable> layout,
            final String filePermissions,
            final String fileOwner,
            final String fileGroup,
            final int maxRandomDelay,
            final boolean createOnDemand,
            final Configuration configuration) {
        if (strategy instanceof DirectWriteRolloverStrategy && fileName != null) {
            LOGGER.error("The fileName attribute must not be specified with the DirectWriteRolloverStrategy");
            return null;
        }
        final String actualName = fileName == null ? filePattern : fileName;
        return narrow(
                RollingRandomAccessFileManager.class,
                getManager(
                        actualName,
                        (name, data) -> {
                            File file = null;
                            long size = 0;
                            long time = System.currentTimeMillis();
                            RandomAccessFile raf = null;
                            boolean fileExistedBefore = false;
                            boolean truncateOnOpen = false;
                            if (fileName != null) {
                                file = new File(name);
                                fileExistedBefore = file.exists();

                                // With `createOnDemand` the file is left untouched until the first write.
                                if (!append && !createOnDemand) {
                                    file.delete();
                                }
                                size = append ? file.length() : 0;
                                if (file.exists()) {
                                    time = file.lastModified();
                                }
                                if (!createOnDemand) {
                                    try {
                                        FileUtils.makeParentDirs(file);
                                        raf = new RandomAccessFile(name, "rw");
                                        if (append) {
                                            final long length = raf.length();
                                            LOGGER.trace("RandomAccessFile {} seek to {}", name, length);
                                            raf.seek(length);
                                        } else {
                                            LOGGER.trace("RandomAccessFile {} set length to 0", name);
                                            raf.setLength(0);
                                        }
                                    } catch (final IOException ex) {
                                        LOGGER.error("Cannot access RandomAccessFile " + ex, ex);
                                        if (raf != null) {
                                            try {
                                                raf.close();
                                            } catch (final IOException e) {
                                                LOGGER.error("Cannot close RandomAccessFile {}", name, e);
                                            }
                                        }
                                        return null;
                                    }
                                } else {
                                    // A `null` file is not open yet: `writeToDestination()` opens it on the first
                                    // write.
                                    truncateOnOpen = !append;
                                }
                            }
                            final boolean writeHeader = !append || file == null || !fileExistedBefore;

                            final RollingRandomAccessFileManager rrm = new RollingRandomAccessFileManager(
                                    data.getLoggerContext(),
                                    raf,
                                    name,
                                    data.getPattern(),
                                    NullOutputStream.getInstance(),
                                    append,
                                    immediateFlush,
                                    bufferSize,
                                    size,
                                    time,
                                    data.getTriggeringPolicy(),
                                    data.getRolloverStrategy(),
                                    advertiseURI,
                                    layout,
                                    filePermissions,
                                    fileOwner,
                                    fileGroup,
                                    writeHeader);
                            rrm.setMaxRandomDelay(data.getMaxRandomDelay());
                            rrm.truncateOnOpen = truncateOnOpen;
                            if (raf != null && rrm.isAttributeViewEnabled()) {
                                rrm.defineAttributeView(file.toPath());
                            }
                            return rrm;
                        },
                        new FactoryData(filePattern, policy, strategy, maxRandomDelay, configuration)));
    }

    /**
     * No longer used, the {@link org.apache.logging.log4j.core.LogEvent#isEndOfBatch()} attribute is used instead.
     * @return {@link Boolean#FALSE}.
     * @deprecated end-of-batch on the event is used instead.
     */
    @Deprecated
    public Boolean isEndOfBatch() {
        return Boolean.FALSE;
    }

    /**
     * No longer used, the {@link org.apache.logging.log4j.core.LogEvent#isEndOfBatch()} attribute is used instead.
     * This method is a no-op.
     * @deprecated end-of-batch on the event is used instead.
     */
    @Deprecated
    public void setEndOfBatch(@SuppressWarnings("unused") final boolean endOfBatch) {}

    // override to make visible for unit tests
    @Override
    protected synchronized void write(
            final byte[] bytes, final int offset, final int length, final boolean immediateFlush) {
        super.write(bytes, offset, length, immediateFlush);
    }

    @Override
    protected synchronized void writeToDestination(final byte[] bytes, final int offset, final int length) {
        try {
            if (randomAccessFile == null) {
                createFileAfterRollover();
            }
            randomAccessFile.write(bytes, offset, length);
            size += length;
        } catch (final IOException ex) {
            final String msg = "Error writing to RandomAccessFile " + getName();
            throw new AppenderLoggingException(msg, ex);
        }
    }

    @Override
    @SuppressFBWarnings(
            value = "PATH_TRAVERSAL_IN",
            justification = "The name of the accessed files is based on a configuration value.")
    protected void createFileAfterRollover() throws IOException {
        final String fileName = getFileName();
        final File file = new File(fileName);
        FileUtils.makeParentDirs(file);
        createFileAfterRollover(fileName);
    }

    @SuppressFBWarnings(
            value = "PATH_TRAVERSAL_IN",
            justification = "The name of the accessed files is based on a configuration value.")
    private void createFileAfterRollover(final String fileName) throws IOException {
        this.randomAccessFile = new RandomAccessFile(fileName, "rw");
        if (isAttributeViewEnabled()) {
            defineAttributeView(Paths.get(fileName));
        }
        if (truncateOnOpen) {
            truncateOnOpen = false;
            randomAccessFile.setLength(0);
        }
        if (isAppend()) {
            randomAccessFile.seek(randomAccessFile.length());
        }
        writeHeader();
    }

    @Override
    public synchronized void flush() {
        flushBuffer(byteBuffer);
    }

    @Override
    public synchronized boolean closeOutputStream() {
        flush();
        if (randomAccessFile != null) {
            try {
                randomAccessFile.close();
                return true;
            } catch (final IOException e) {
                logError("Unable to close RandomAccessFile", e);
                return false;
            } finally {
                // Clear the reference to the closed file, so that a subsequent write
                // lazily reopens it instead of writing to the closed one. This allows
                // recovery when reopening the active file after a rollover fails
                // transiently.
                randomAccessFile = null;
            }
        }
        return true;
    }

    /**
     * Returns the buffer capacity.
     *
     * @return the buffer size
     */
    @Override
    public int getBufferSize() {
        return byteBuffer.capacity();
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
    }
}
