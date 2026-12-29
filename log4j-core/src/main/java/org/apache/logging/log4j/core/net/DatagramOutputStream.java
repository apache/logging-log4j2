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
package org.apache.logging.log4j.core.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.net.UnknownHostException;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.appender.AppenderLoggingException;
import org.apache.logging.log4j.status.StatusLogger;

/**
 * OutputStream for UDP connections.
 */
public class DatagramOutputStream extends OutputStream {

    /**
     * Allow subclasses access to the status logger without creating another instance.
     */
    protected static final Logger LOGGER = StatusLogger.getLogger();

    /**
     * IPv4 UDP payload limit (65,535 - 8 UDP - 20 IP). {@link DatagramSocket#send} rejects larger packets.
     */
    private static final int MAX_DATAGRAM_LENGTH = 65_507;

    private static final int SHIFT_1 = 8;
    private static final int SHIFT_2 = 16;
    private static final int SHIFT_3 = 24;

    private DatagramSocket datagramSocket;
    private final String host;
    private InetAddress inetAddress;
    private boolean resolutionFailureLogged;
    private final int port;

    private final ByteArrayOutputStream data = new ByteArrayOutputStream();

    private long droppedLength;

    /**
     * Number of leading bytes of {@link #data} that are the layout header: either written by
     * {@code OutputStreamManager} when the stream is created, or queued by {@link #flush()} for the next datagram.
     */
    private int queuedHeaderLength;

    private final byte[] header;
    private final byte[] footer;

    /**
     * The Constructor.
     * @param host The host to connect to.
     * @param port The port on the host.
     */
    public DatagramOutputStream(final String host, final int port, final byte[] header, final byte[] footer) {
        this.host = host;
        this.port = port;
        this.header = header;
        this.footer = footer;
        try {
            datagramSocket = new DatagramSocket();
        } catch (final SocketException ex) {
            final String msg = "Could not instantiate DatagramSocket to " + host;
            LOGGER.error(msg, ex);
            throw new AppenderLoggingException(msg, ex);
        }
    }

    @Override
    public synchronized void write(final byte[] bytes, final int offset, final int length) throws IOException {
        if (isLayoutHeader(bytes, offset, length)) {
            queuedHeaderLength = length;
        }
        copy(bytes, offset, length);
    }

    @Override
    public synchronized void write(final int i) throws IOException {
        copy(new byte[] {(byte) (i >>> SHIFT_3), (byte) (i >>> SHIFT_2), (byte) (i >>> SHIFT_1), (byte) i}, 0, 4);
    }

    @Override
    public synchronized void write(final byte[] bytes) throws IOException {
        copy(bytes, 0, bytes.length);
    }

    @Override
    public synchronized void flush() throws IOException {
        try {
            if (hasPayload()) {
                if (this.datagramSocket != null && this.inetAddress == null) {
                    this.inetAddress = resolveHost();
                }
                if (this.datagramSocket != null && this.inetAddress != null) {
                    if (footer != null) {
                        copy(footer, 0, footer.length);
                    }
                    if (droppedLength > 0) {
                        LOGGER.warn(
                                "UDP datagram of {} bytes exceeds the maximum of {} bytes and will be dropped",
                                droppedLength,
                                MAX_DATAGRAM_LENGTH);
                    } else {
                        final byte[] payload = data.toByteArray();
                        datagramSocket.send(new DatagramPacket(payload, payload.length, inetAddress, port));
                    }
                }
            }
        } finally {
            data.reset();
            droppedLength = 0;
            if (header != null) {
                copy(header, 0, header.length);
            }
            queuedHeaderLength = data.size();
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (datagramSocket != null) {
            if (data.size() > 0 || droppedLength > 0) {
                flush();
            }
            datagramSocket.close();
            datagramSocket = null;
        }
    }

    private boolean hasPayload() {
        return data.size() > queuedHeaderLength || droppedLength > 0;
    }

    /**
     * {@code OutputStreamManager} writes the layout header through {@link #write(byte[], int, int)} when the
     * stream is created, before any event, so those bytes are not payload either.
     */
    private boolean isLayoutHeader(final byte[] bytes, final int offset, final int length) {
        if (header == null || length == 0 || length != header.length || data.size() > 0 || droppedLength > 0) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            if (bytes[offset + i] != header[i]) {
                return false;
            }
        }
        return true;
    }

    private InetAddress resolveHost() {
        try {
            return InetAddress.getByName(host);
        } catch (final UnknownHostException ex) {
            if (resolutionFailureLogged) {
                LOGGER.debug("Could not resolve host {}; datagrams will be dropped until it resolves", host);
            } else {
                LOGGER.warn("Could not resolve host {}; datagrams will be dropped until it resolves", host);
                resolutionFailureLogged = true;
            }
            return null;
        }
    }

    private void copy(final byte[] bytes, final int offset, final int length) {
        if (droppedLength > 0 || (long) data.size() + length > MAX_DATAGRAM_LENGTH) {
            droppedLength = (droppedLength > 0 ? droppedLength : data.size()) + length;
            return;
        }
        data.write(bytes, offset, length);
    }
}
