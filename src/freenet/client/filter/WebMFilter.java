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
 * Whitelist filter for WebM (VP8/VP9/AV1 video, Opus/Vorbis audio) and, with
 * {@link #matroska()}, for Matroska (MKV/MKA) with a slightly longer codec list.
 * Attachments, Tags, Chapters and every other element that is not whitelisted are voided.
 * Layout preserving: elements that are not whitelisted are replaced by EBML Void
 * elements of exactly the same total length.
 */
public class WebMFilter implements ContentDataFilter {

    private static final long ID_EBML = 0x1A45DFA3L;
    private static final long ID_SEGMENT = 0x18538067L;
    private static final long ID_CLUSTER = 0x1F43B675L;
    private static final long ID_DOCTYPE = 0x4282L;
    private static final long ID_CODEC_ID = 0x86L;
    private static final long ID_CONTENT_ENCODINGS = 0x6D80L;

    private static final int MAX_ELEMENT_BYTES = 32 * 1024 * 1024;
    private static final int MAX_DEPTH = 8;
    private static final int MAX_ELEMENTS = 1000000;

    private static final Set<String> WEBM_CODECS = new HashSet<String>(Arrays.asList(
            "V_VP8", "V_VP9", "V_AV1", "A_OPUS", "A_VORBIS"));
    private static final Set<String> MATROSKA_CODECS = new HashSet<String>(Arrays.asList(
            "V_VP8", "V_VP9", "V_AV1", "V_MPEG4/ISO/AVC", "A_OPUS", "A_VORBIS", "A_AAC"));
    private static final Set<String> WEBM_DOCTYPES = new HashSet<String>(Arrays.asList("webm"));
    private static final Set<String> MATROSKA_DOCTYPES = new HashSet<String>(Arrays.asList("matroska", "webm"));

    private final Set<String> codecs;
    private final Set<String> docTypes;
    private final boolean matroska;

    /** Filter for WebM. */
    public WebMFilter() {
        this(false);
    }

    private WebMFilter(boolean matroska) {
        this.matroska = matroska;
        this.codecs = matroska ? MATROSKA_CODECS : WEBM_CODECS;
        this.docTypes = matroska ? MATROSKA_DOCTYPES : WEBM_DOCTYPES;
    }

    /** Filter for Matroska (.mkv, .mka): also H.264 and AAC, DocType matroska or webm. */
    public static WebMFilter matroska() {
        return new WebMFilter(true);
    }

    private static final Map<Long, Set<Long>> ALLOWED = new HashMap<Long, Set<Long>>();

    private static void allow(long parent, long... kids) {
        Set<Long> s = new HashSet<Long>();
        for (long k : kids) s.add(k);
        ALLOWED.put(parent, s);
    }

    static {
        allow(0L, ID_EBML, ID_SEGMENT, ID_CLUSTER);
        allow(ID_EBML, 0x4286L, 0x42F7L, 0x42F2L, 0x42F3L, 0x4282L, 0x4287L, 0x4285L);
        allow(ID_SEGMENT, 0x114D9B74L, 0x1549A966L, 0x1654AE6BL, ID_CLUSTER, 0x1C53BB6BL);
        allow(0x114D9B74L, 0x4DBBL);
        allow(0x4DBBL, 0x53ABL, 0x53ACL);
        allow(0x1549A966L, 0x2AD7B1L, 0x4489L);
        allow(0x1654AE6BL, 0xAEL);
        allow(0xAEL, 0xD7L, 0x73C5L, 0x83L, 0xB9L, 0x88L, 0x9CL, 0x23E383L, 0x86L, 0x63A2L,
                0x56AAL, 0x56BBL, 0x22B59CL, 0xE0L, 0xE1L);
        allow(0xE0L, 0xB0L, 0xBAL, 0x54B0L, 0x54BAL, 0x9AL, 0x53B8L, 0x55B0L, 0x53C0L);
        allow(0x55B0L, 0x55B1L, 0x55B2L, 0x55B3L, 0x55B4L, 0x55B5L, 0x55B6L, 0x55B7L, 0x55B8L,
                0x55B9L, 0x55BAL, 0x55BBL, 0x55BCL, 0x55BDL, 0x55D0L);
        allow(0x55D0L, 0x55D1L, 0x55D2L, 0x55D3L, 0x55D4L, 0x55D5L, 0x55D6L, 0x55D7L, 0x55D8L,
                0x55D9L, 0x55DAL);
        allow(0xE1L, 0xB5L, 0x9FL, 0x6264L, 0x78B5L);
        allow(ID_CLUSTER, 0xE7L, 0xA3L, 0xA0L, 0xABL);
        allow(0xA0L, 0xA1L, 0x9BL, 0xFBL, 0x75A2L, 0x75A1L);
        allow(0x75A1L, 0xA6L);
        allow(0xA6L, 0xA5L, 0xEEL);
        allow(0x1C53BB6BL, 0xBBL);
        allow(0xBBL, 0xB3L, 0xB7L);
        allow(0xB7L, 0xF7L, 0xF1L, 0xF0L, 0x5378L, 0xB2L);
    }

    @Override
    public void readFilter(InputStream input, OutputStream output, String charset,
            Map<String, String> otherParams, String schemeHostAndPort, FilterCallback cb)
            throws DataFilterException, IOException {
        new Run(this).filter(input, output);
    }

    private static boolean allowedUnder(long parent, long id) {
        Set<Long> s = ALLOWED.get(parent);
        return s != null && s.contains(id);
    }

    private static final class Header {
        long id;
        long size; // -1 = unknown
        byte[] raw;

        static Header read(DataInputStream in) throws IOException, DataFilterException {
            int first = in.read();
            if (first < 0) return null;
            try {
                int idLen = vintLen(first);
                if (idLen > 4) throw fail("invalid element id");
                byte[] tmp = new byte[16];
                tmp[0] = (byte) first;
                in.readFully(tmp, 1, idLen - 1);
                long id = 0;
                for (int i = 0; i < idLen; i++) id = (id << 8) | (tmp[i] & 0xFF);
                int s = in.read();
                if (s < 0) throw fail("truncated element header");
                int sLen = vintLen(s);
                if (sLen > 8) throw fail("invalid element size");
                tmp[idLen] = (byte) s;
                in.readFully(tmp, idLen + 1, sLen - 1);
                long size = s & (0xFF >> sLen);
                for (int i = 1; i < sLen; i++) size = (size << 8) | (tmp[idLen + i] & 0xFF);
                if (size == (1L << (7 * sLen)) - 1) size = -1;
                Header h = new Header();
                h.id = id;
                h.size = size;
                h.raw = Arrays.copyOf(tmp, idLen + sLen);
                return h;
            } catch (EOFException e) {
                throw fail("truncated element header");
            }
        }
    }

    private static int vintLen(int first) {
        return Integer.numberOfLeadingZeros(first & 0xFF) - 23; // 9 means invalid (zero byte)
    }

    private static final class Run {
        private final WebMFilter f;
        private int elements;
        private boolean sawEbml, sawDocType, sawData;

        Run(WebMFilter f) {
            this.f = f;
        }

        void filter(InputStream input, OutputStream output) throws DataFilterException, IOException {
            DataInputStream in = new DataInputStream(new BufferedInputStream(input));
            OutputStream out = new BufferedOutputStream(output);
            Header h;
            while ((h = Header.read(in)) != null) {
                if (h.id == ID_SEGMENT) {
                    sawData = true;
                    out.write(h.raw);
                    copySegment(in, out, h);
                } else if (h.id == ID_EBML) {
                    sawEbml = true;
                    handle(in, out, h, 0L);
                } else if (h.id == ID_CLUSTER) {
                    sawData = true;
                    handle(in, out, h, 0L);
                } else {
                    voidStream(in, out, h);
                }
            }
            if (!sawData) throw fail("no Segment or Cluster found");
            if (sawEbml && !sawDocType) throw fail("missing DocType");
            out.flush();
        }

        private void copySegment(DataInputStream in, OutputStream out, Header seg)
                throws DataFilterException, IOException {
            long remaining = seg.size; // -1 = until EOF
            while (remaining != 0) {
                Header c = Header.read(in);
                if (c == null) {
                    if (remaining > 0) throw fail("truncated segment");
                    break;
                }
                if (c.size < 0) throw fail("unknown-size element inside segment");
                long total = c.raw.length + c.size;
                if (remaining > 0) {
                    if (total > remaining) throw fail("element exceeds segment");
                    remaining -= total;
                }
                handle(in, out, c, ID_SEGMENT);
            }
        }

        private void handle(DataInputStream in, OutputStream out, Header h, long parent)
                throws DataFilterException, IOException {
            if (h.size < 0) throw fail("unknown-size element not supported");
            if (!allowedUnder(parent, h.id)) {
                voidStream(in, out, h);
                return;
            }
            if (h.size > MAX_ELEMENT_BYTES) throw fail("element too large");
            byte[] buf = new byte[h.raw.length + (int) h.size];
            System.arraycopy(h.raw, 0, buf, 0, h.raw.length);
            try {
                in.readFully(buf, h.raw.length, (int) h.size);
            } catch (EOFException e) {
                throw fail("truncated element");
            }
            filterRange(buf, 0, buf.length, 0, parent);
            out.write(buf);
        }

        private void voidStream(DataInputStream in, OutputStream out, Header h)
                throws DataFilterException, IOException {
            if (h.size < 0) throw fail("unknown-size element not supported");
            long total = h.raw.length + h.size;
            byte[] hdr = voidHeader(total);
            out.write(hdr);
            // Input: only the payload (h.size bytes) is left, the header is already read.
            // Output: the Void header plus zeros, so that the element keeps its total length.
            long toRead = h.size;
            byte[] buf = new byte[65536];
            while (toRead > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, toRead));
                if (r < 0) throw fail("truncated data");
                toRead -= r;
            }
            long zeros = total - hdr.length;
            Arrays.fill(buf, (byte) 0);
            while (zeros > 0) {
                int n = (int) Math.min(buf.length, zeros);
                out.write(buf, 0, n);
                zeros -= n;
            }
        }

        private void filterRange(byte[] b, int start, int end, int depth, long parent)
                throws DataFilterException {
            if (depth > MAX_DEPTH) throw fail("elements nested too deeply");
            int p = start;
            while (p < end) {
                if (++elements > MAX_ELEMENTS) throw fail("too many elements");
                int idLen = vintLen(b[p]);
                if (idLen > 4 || p + idLen >= end) throw fail("invalid element id");
                long id = 0;
                for (int i = 0; i < idLen; i++) id = (id << 8) | (b[p + i] & 0xFF);
                int q = p + idLen;
                int sLen = vintLen(b[q]);
                if (sLen > 8 || q + sLen > end) throw fail("invalid element size");
                long size = (b[q] & 0xFF) & (0xFF >> sLen);
                for (int i = 1; i < sLen; i++) size = (size << 8) | (b[q + i] & 0xFF);
                if (size == (1L << (7 * sLen)) - 1) throw fail("unknown-size element not supported");
                long total = idLen + sLen + size;
                if (total > end - p) throw fail("element exceeds parent");
                int pay = q + sLen;
                int pe = p + (int) total;

                if (id == ID_CONTENT_ENCODINGS) throw fail("compressed or encrypted tracks not supported");
                if (!allowedUnder(parent, id)) {
                    byte[] hdr = voidHeader(total);
                    System.arraycopy(hdr, 0, b, p, hdr.length);
                    Arrays.fill(b, p + hdr.length, pe, (byte) 0);
                } else if (id == ID_DOCTYPE) {
                    String doc = new String(b, pay, pe - pay, StandardCharsets.ISO_8859_1);
                    if (!f.docTypes.contains(doc))
                        throw fail(f.matroska ? "DocType is not matroska or webm" : "DocType is not webm");
                    sawDocType = true;
                } else if (id == ID_CODEC_ID) {
                    String codec = new String(b, pay, pe - pay, StandardCharsets.ISO_8859_1);
                    if (!f.codecs.contains(codec) && !(f.matroska && codec.startsWith("A_AAC/")))
                        throw fail("codec not allowed");
                } else if (ALLOWED.containsKey(id)) {
                    filterRange(b, pay, pe, depth + 1, id);
                }
                p = pe;
            }
        }
    }

    /** EBML Void element header (id 0xEC plus a size field) so the whole element is 'total' bytes. */
    private static byte[] voidHeader(long total) throws DataFilterException {
        for (int n = 1; n <= 8; n++) {
            long payload = total - 1 - n;
            if (payload >= 0 && payload < (1L << (7 * n)) - 1) {
                byte[] h = new byte[1 + n];
                h[0] = (byte) 0xEC;
                long v = payload;
                for (int i = n; i >= 1; i--) {
                    h[i] = (byte) (v & 0xFF);
                    v >>>= 8;
                }
                h[1] |= (byte) (0x80 >> (n - 1));
                return h;
            }
        }
        throw fail("element cannot be replaced");
    }

    private static DataFilterException fail(String why) {
        return new DataFilterException("Invalid WebM or Matroska", "Invalid WebM or Matroska",
                "The WebM or Matroska data could not be filtered safely: " + why);
    }
}
