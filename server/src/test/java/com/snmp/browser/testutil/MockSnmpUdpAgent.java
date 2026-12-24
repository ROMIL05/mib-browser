package com.snmp.browser.testutil;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Lightweight in-memory SNMPv2c UDP Test Agent for JUnit Integration Tests.
 * Implements real ASN.1 BER packet decoding/encoding over UDP sockets so Go gosnmp
 * executes genuine network roundtrips during tests.
 */
public class MockSnmpUdpAgent implements Closeable {

    public static final Comparator<String> OID_COMPARATOR = (a, b) -> {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.min(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int cmp = Integer.compare(Integer.parseInt(pa[i]), Integer.parseInt(pb[i]));
            if (cmp != 0) return cmp;
        }
        return Integer.compare(pa.length, pb.length);
    };

    private static final class BerValue {
        final byte tag;
        final byte[] valueBytes;

        BerValue(byte tag, byte[] valueBytes) {
            this.tag = tag;
            this.valueBytes = valueBytes;
        }
    }

    private final DatagramSocket socket;
    private final NavigableMap<String, BerValue> mib = new TreeMap<>(OID_COMPARATOR);
    private final Thread worker;
    private volatile boolean running = true;
    private volatile String requiredCommunity;

    public MockSnmpUdpAgent() throws Exception {
        this.socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        mib.put("1.3.6.1.2.1.1.1.0", new BerValue((byte) 0x04, "Linux Test-Switch 6.8.0".getBytes(StandardCharsets.UTF_8)));
        mib.put("1.3.6.1.2.1.1.3.0", new BerValue((byte) 0x43, encodeUint32(123456)));
        mib.put("1.3.6.1.2.1.1.4.0", new BerValue((byte) 0x04, "admin@snmp.local".getBytes(StandardCharsets.UTF_8)));
        mib.put("1.3.6.1.2.1.1.5.0", new BerValue((byte) 0x04, "test-switch-01".getBytes(StandardCharsets.UTF_8)));

        this.worker = new Thread(this::serveLoop, "mock-snmp-udp-agent");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    public synchronized void putString(String oid, String value) {
        mib.put(oid, new BerValue((byte) 0x04, value.getBytes(StandardCharsets.UTF_8)));
    }

    public synchronized void putInt(String oid, int value) {
        mib.put(oid, new BerValue((byte) 0x02, new byte[]{(byte) value}));
    }

    public synchronized void putCounter32(String oid, long value) {
        mib.put(oid, new BerValue((byte) 0x41, encodeUint32(value)));
    }

    public void setRequiredCommunity(String requiredCommunity) {
        this.requiredCommunity = requiredCommunity;
    }

    public int getPort() {
        return socket.getLocalPort();
    }

    @Override
    public void close() {
        running = false;
        socket.close();
    }

    private void serveLoop() {
        byte[] buf = new byte[4096];
        while (running) {
            try {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                socket.receive(pkt);
                byte[] reqBytes = Arrays.copyOf(pkt.getData(), pkt.getLength());
                byte[] respBytes = handlePacket(reqBytes);
                if (respBytes != null) {
                    socket.send(new DatagramPacket(respBytes, respBytes.length, pkt.getAddress(), pkt.getPort()));
                }
            } catch (Exception ignored) {
                if (!running) break;
            }
        }
    }

    private synchronized byte[] handlePacket(byte[] data) throws Exception {
        BerReader r = new BerReader(data);
        r.expectTag((byte) 0x30); // Message SEQUENCE
        int msgEnd = r.readLength() + r.pos;

        byte[] versionTlv = r.readRawTlv();
        byte[] communityTlv = r.readRawTlv();
        if (requiredCommunity != null && communityTlv.length >= 2) {
            String reqComm = new String(communityTlv, 2, communityTlv.length - 2, StandardCharsets.UTF_8);
            if (!requiredCommunity.equals(reqComm)) {
                return null; // Simulate real SNMP silent drop on community mismatch
            }
        }

        byte pduTag = r.readTag();
        int pduLen = r.readLength();
        byte[] requestIdTlv = r.readRawTlv();
        int errOrNonRep = r.readInt();
        int errIdxOrMaxRep = r.readInt();

        r.expectTag((byte) 0x30); // VarBindList SEQUENCE
        int vblLen = r.readLength();
        int vblEnd = r.pos + vblLen;

        List<String> reqOids = new ArrayList<>();
        List<BerValue> reqVals = new ArrayList<>();
        while (r.pos < vblEnd && r.pos < msgEnd) {
            r.expectTag((byte) 0x30);
            r.readLength();
            byte oidTag = r.readTag();
            if (oidTag != 0x06) throw new IllegalStateException("Expected OID tag 0x06");
            int oidLen = r.readLength();
            reqOids.add(decodeOid(r.readBytes(oidLen)));

            byte valTag = r.readTag();
            int valLen = r.readLength();
            reqVals.add(new BerValue(valTag, r.readBytes(valLen)));
        }

        List<Map.Entry<String, BerValue>> respVars = new ArrayList<>();
        switch (pduTag) {
            case (byte) 0xA0 -> { // GetRequest
                for (String oid : reqOids) {
                    BerValue val = mib.get(oid);
                    respVars.add(Map.entry(oid, val != null ? val : new BerValue((byte) 0x80, new byte[0])));
                }
            }
            case (byte) 0xA1 -> { // GetNextRequest
                for (String oid : reqOids) {
                    Map.Entry<String, BerValue> next = mib.higherEntry(oid);
                    respVars.add(next != null ? next : Map.entry(oid, new BerValue((byte) 0x82, new byte[0])));
                }
            }
            case (byte) 0xA5 -> { // GetBulkRequest
                int nonRep = Math.min(errOrNonRep, reqOids.size());
                for (int i = 0; i < nonRep; i++) {
                    Map.Entry<String, BerValue> next = mib.higherEntry(reqOids.get(i));
                    respVars.add(next != null ? next : Map.entry(reqOids.get(i), new BerValue((byte) 0x82, new byte[0])));
                }
                List<String> cursors = new ArrayList<>(reqOids.subList(nonRep, reqOids.size()));
                for (int rep = 0; rep < errIdxOrMaxRep; rep++) {
                    for (int i = 0; i < cursors.size(); i++) {
                        String cur = cursors.get(i);
                        Map.Entry<String, BerValue> next = mib.higherEntry(cur);
                        if (next != null) {
                            respVars.add(next);
                            cursors.set(i, next.getKey());
                        } else {
                            respVars.add(Map.entry(cur, new BerValue((byte) 0x82, new byte[0])));
                        }
                    }
                }
            }
            case (byte) 0xA3 -> { // SetRequest
                for (int i = 0; i < reqOids.size(); i++) {
                    String oid = reqOids.get(i);
                    BerValue val = reqVals.get(i);
                    mib.put(oid, val);
                    respVars.add(Map.entry(oid, val));
                }
            }
            default -> {
                return null;
            }
        }

        // Encode VarBindList
        ByteArrayOutputStream vblOut = new ByteArrayOutputStream();
        for (Map.Entry<String, BerValue> entry : respVars) {
            ByteArrayOutputStream vb = new ByteArrayOutputStream();
            writeTlv(vb, (byte) 0x06, encodeOid(entry.getKey()));
            writeTlv(vb, entry.getValue().tag, entry.getValue().valueBytes);
            writeTlv(vblOut, (byte) 0x30, vb.toByteArray());
        }

        // Encode GetResponse PDU (0xA2)
        ByteArrayOutputStream pduOut = new ByteArrayOutputStream();
        pduOut.write(requestIdTlv);
        writeTlv(pduOut, (byte) 0x02, new byte[]{0x00}); // error-status = 0
        writeTlv(pduOut, (byte) 0x02, new byte[]{0x00}); // error-index = 0
        writeTlv(pduOut, (byte) 0x30, vblOut.toByteArray());

        // Encode Outer Message
        ByteArrayOutputStream msgOut = new ByteArrayOutputStream();
        msgOut.write(versionTlv);
        msgOut.write(communityTlv);
        writeTlv(msgOut, (byte) 0xA2, pduOut.toByteArray());

        ByteArrayOutputStream packetOut = new ByteArrayOutputStream();
        writeTlv(packetOut, (byte) 0x30, msgOut.toByteArray());
        return packetOut.toByteArray();
    }

    private static void writeTlv(ByteArrayOutputStream out, byte tag, byte[] content) throws Exception {
        out.write(tag);
        int len = content.length;
        if (len < 128) {
            out.write(len);
        } else if (len < 256) {
            out.write(0x81);
            out.write(len);
        } else {
            out.write(0x82);
            out.write((len >> 8) & 0xFF);
            out.write(len & 0xFF);
        }
        out.write(content);
    }

    private static byte[] encodeUint32(long val) {
        if (val == 0) return new byte[]{0};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int shift = 24; shift >= 0; shift -= 8) {
            byte b = (byte) ((val >> shift) & 0xFF);
            if (out.size() > 0 || b != 0) {
                if (out.size() == 0 && (b & 0x80) != 0) {
                    out.write(0); // positive sign byte
                }
                out.write(b);
            }
        }
        return out.toByteArray();
    }

    private static String decodeOid(byte[] bytes) {
        if (bytes.length == 0) return "";
        StringBuilder sb = new StringBuilder();
        int first = bytes[0] & 0xFF;
        sb.append(first / 40).append('.').append(first % 40);
        long value = 0;
        for (int i = 1; i < bytes.length; i++) {
            int b = bytes[i] & 0xFF;
            value = (value << 7) | (b & 0x7F);
            if ((b & 0x80) == 0) {
                sb.append('.').append(value);
                value = 0;
            }
        }
        return sb.toString();
    }

    private static byte[] encodeOid(String oid) {
        String[] parts = oid.split("\\.");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int first = Integer.parseInt(parts[0]) * 40 + Integer.parseInt(parts[1]);
        out.write(first);
        for (int i = 2; i < parts.length; i++) {
            long sub = Long.parseLong(parts[i]);
            if (sub == 0) {
                out.write(0);
                continue;
            }
            List<Byte> bytes = new ArrayList<>();
            while (sub > 0) {
                bytes.add(0, (byte) (sub & 0x7F));
                sub >>= 7;
            }
            for (int j = 0; j < bytes.size() - 1; j++) {
                out.write(bytes.get(j) | 0x80);
            }
            out.write(bytes.get(bytes.size() - 1));
        }
        return out.toByteArray();
    }

    private static final class BerReader {
        final byte[] buf;
        int pos = 0;

        BerReader(byte[] buf) { this.buf = buf; }

        byte readTag() { return buf[pos++]; }

        void expectTag(byte expected) {
            byte actual = readTag();
            if (actual != expected) {
                throw new IllegalStateException("Expected BER tag " + expected + " got " + actual);
            }
        }

        int readLength() {
            int b = buf[pos++] & 0xFF;
            if ((b & 0x80) == 0) return b;
            int numBytes = b & 0x7F;
            int len = 0;
            for (int i = 0; i < numBytes; i++) {
                len = (len << 8) | (buf[pos++] & 0xFF);
            }
            return len;
        }

        byte[] readBytes(int len) {
            byte[] out = Arrays.copyOfRange(buf, pos, pos + len);
            pos += len;
            return out;
        }

        byte[] readRawTlv() {
            int start = pos;
            pos++; // tag
            int len = readLength();
            pos += len;
            return Arrays.copyOfRange(buf, start, pos);
        }

        int readInt() {
            expectTag((byte) 0x02);
            int len = readLength();
            int val = 0;
            for (int i = 0; i < len; i++) {
                val = (val << 8) | (buf[pos++] & 0xFF);
            }
            return val;
        }
    }
}
