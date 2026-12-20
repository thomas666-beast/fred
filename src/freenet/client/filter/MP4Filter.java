package freenet.client.filter;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Whitelist filter for fragmented MP4 (init segments and media segments).
 * Layout preserving: unknown boxes are turned into zeroed 'free' boxes of the same size,
 * so all offsets inside the file stay valid.
 */
public class MP4Filter implements ContentDataFilter {

    private static final long MAX_BOX_BYTES = 32L * 1024 * 1024;
    private static final int MAX_DEPTH = 10;
    private static final int MAX_BOXES = 500000;

    private static final Map<String, Set<String>> ALLOWED = new HashMap<String, Set<String>>();
    private static final Set<String> VIDEO_ENTRIES = set("avc1", "avc3", "vp09", "av01");
    private static final Set<String> AUDIO_ENTRIES = set("mp4a", "Opus");

    static {
        allow("", "ftyp", "styp", "moov", "moof", "sidx");
        allow("moov", "mvhd", "trak", "mvex");
        allow("trak", "tkhd", "mdia", "edts");
        allow("edts", "elst");
        allow("mdia", "mdhd", "hdlr", "minf");
        allow("minf", "vmhd", "smhd", "dinf", "stbl");
        allow("dinf", "dref");
        allow("stbl", "stsd", "stts", "stsc", "stsz", "stz2", "stco", "co64",
                "ctts", "stss", "sdtp", "sbgp", "sgpd");
        allow("mvex", "mehd", "trex");
        allow("moof", "mfhd", "traf");
        allow("traf", "tfhd", "tfdt", "trun", "sdtp", "sbgp", "sgpd");
        allow("visual", "avcC", "vpcC", "av1C", "pasp", "colr", "btrt", "clap");
        allow("audio", "esds", "dOps", "btrt");
    }

    private static Set<String> set(String... v) {
        return new HashSet<String>(Arrays.asList(v));
    }

    private static void allow(String parent, String... kids) {
        ALLOWED.put(parent, set(kids));
    }

    @Override
    public void readFilter(InputStream input, OutputStream output, String charset,
            Map<String, String> otherParams, String schemeHostAndPort, FilterCallback cb)
            throws DataFilterException, IOException {
        new Run().filter(input, output);
    }

    private static final class Run {
        private int boxes;

        void filter(InputStream input, OutputStream output) throws DataFilterException, IOException {
            DataInputStream in = new DataInputStream(new BufferedInputStream(input));
            OutputStream out = new BufferedOutputStream(output);
            boolean sawMovie = false;
            while (true) {
                byte[] head = new byte[16];
                int n = readUpTo(in, head, 8);
                if (n == 0) break;
                if (n < 8) throw fail("truncated box header");
                long size = u32(head, 0);
                int hdr = 8;
                if (size == 1) {
                    try {
                        in.readFully(head, 8, 8);
                    } catch (EOFException e) {
                        throw fail("truncated box header");
                    }
                    size = u64(head, 8);
                    hdr = 16;
                }
                if (size < hdr) throw fail("unsupported box size");
                if (++boxes > MAX_BOXES) throw fail("too many boxes");
                String type = type(head, 4);
                long payload = size - hdr;

                if ("mdat".equals(type)) {
                    out.write(head, 0, hdr);
                    copy(in, out, payload, false);
                } else if (ALLOWED.get("").contains(type)) {
                    if (payload > MAX_BOX_BYTES) throw fail("box too large");
                    byte[] buf = new byte[(int) (hdr + payload)];
                    System.arraycopy(head, 0, buf, 0, hdr);
                    try {
                        in.readFully(buf, hdr, (int) payload);
                    } catch (EOFException e) {
                        throw fail("truncated box");
                    }
                    filterRange(buf, 0, buf.length, 0, "");
                    out.write(buf);
                    if (type.equals("moov") || type.equals("moof")) sawMovie = true;
                } else {
                    head[4] = 'f'; head[5] = 'r'; head[6] = 'e'; head[7] = 'e';
                    out.write(head, 0, hdr);
                    copy(in, out, payload, true);
                }
            }
            if (!sawMovie) throw fail("no moov or moof box found");
            out.flush();
        }

        private void filterRange(byte[] b, int start, int end, int depth, String parent)
                throws DataFilterException {
            if (depth > MAX_DEPTH) throw fail("boxes nested too deeply");
            int p = start;
            while (p < end) {
                if (end - p < 8) throw fail("truncated box header");
                if (++boxes > MAX_BOXES) throw fail("too many boxes");
                long size = u32(b, p);
                String type = type(b, p + 4);
                int hdr = 8;
                if (size == 1) {
                    if (end - p < 16) throw fail("truncated box header");
                    size = u64(b, p + 8);
                    hdr = 16;
                }
                if (size < hdr || size > end - p) throw fail("bad box size for " + safe(type));
                int boxEnd = p + (int) size;
                int payload = p + hdr;

                Set<String> ok = ALLOWED.get(parent);
                if (ok == null || !ok.contains(type)) {
                    blank(b, p, hdr, boxEnd);
                } else if (type.equals("dref")) {
                    checkDref(b, payload, boxEnd);
                } else if (type.equals("stsd")) {
                    checkStsd(b, payload, boxEnd, depth);
                } else if (ALLOWED.containsKey(type)) {
                    filterRange(b, payload, boxEnd, depth + 1, type);
                }
                p = boxEnd;
            }
        }

        private void checkDref(byte[] b, int payload, int end) throws DataFilterException {
            if (end - payload < 8) throw fail("short dref");
            long count = u32(b, payload + 4);
            int q = payload + 8;
            for (long i = 0; i < count; i++) {
                if (end - q < 12) throw fail("truncated dref");
                boolean selfContained = (b[q + 11] & 1) != 0;
                if (u32(b, q) != 12 || !"url ".equals(type(b, q + 4)) || !selfContained)
                    throw fail("external data references are not allowed");
                q += 12;
            }
            if (q != end) throw fail("bad dref length");
        }

        private void checkStsd(byte[] b, int payload, int end, int depth) throws DataFilterException {
            if (end - payload < 8) throw fail("short stsd");
            long count = u32(b, payload + 4);
            int p = payload + 8;
            for (long i = 0; i < count; i++) {
                if (end - p < 8) throw fail("truncated sample entry");
                long size = u32(b, p);
                String type = type(b, p + 4);
                if (size < 8 || size > end - p) throw fail("bad sample entry size");
                if (++boxes > MAX_BOXES) throw fail("too many boxes");
                int e = p + (int) size;
                int fields;
                String kind;
                if (VIDEO_ENTRIES.contains(type)) {
                    fields = 78; kind = "visual";
                } else if (AUDIO_ENTRIES.contains(type)) {
                    fields = 28; kind = "audio";
                } else {
                    throw fail("codec not allowed: " + safe(type));
                }
                int childStart = p + 8 + fields;
                if (childStart > e) throw fail("short sample entry");
                if (kind.equals("audio") && u16(b, p + 16) != 0)
                    throw fail("unsupported audio sample entry version");
                filterRange(b, childStart, e, depth + 1, kind);
                p = e;
            }
            if (p != end) throw fail("bad stsd length");
        }
    }

    private static void blank(byte[] b, int pos, int hdr, int boxEnd) {
        b[pos + 4] = 'f'; b[pos + 5] = 'r'; b[pos + 6] = 'e'; b[pos + 7] = 'e';
        Arrays.fill(b, pos + hdr, boxEnd, (byte) 0);
    }

    private static void copy(DataInputStream in, OutputStream out, long n, boolean zero)
            throws IOException, DataFilterException {
        byte[] buf = new byte[65536];
        while (n > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, n));
            if (r < 0) throw fail("truncated data");
            if (zero) Arrays.fill(buf, 0, r, (byte) 0);
            out.write(buf, 0, r);
            n -= r;
        }
    }

    private static int readUpTo(InputStream in, byte[] b, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int r = in.read(b, off, len - off);
            if (r < 0) break;
            off += r;
        }
        return off;
    }

    private static long u32(byte[] b, int o) {
        return ((b[o] & 0xFFL) << 24) | ((b[o + 1] & 0xFFL) << 16)
                | ((b[o + 2] & 0xFFL) << 8) | (b[o + 3] & 0xFFL);
    }

    private static long u64(byte[] b, int o) {
        return (u32(b, o) << 32) | u32(b, o + 4);
    }

    private static int u16(byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }

    private static String type(byte[] b, int o) {
        return new String(b, o, 4, StandardCharsets.ISO_8859_1);
    }

    private static String safe(String s) {
        return s.replaceAll("[^ -~]", "?");
    }

    private static DataFilterException fail(String why) {
        return new DataFilterException("Invalid MP4", "Invalid MP4",
                "The MP4 data could not be filtered safely: " + why);
    }
}
