package pl.tymon.pilotmibox;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Minimalna obsluga formatu protobuf - tylko to, czego wymaga protokol pilota. */
final class Pb {
    private static final int MAX_FRAME = 1 << 20;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    Pb num(int field, long value) {
        varint(out, (long) field << 3);
        varint(out, value);
        return this;
    }

    Pb bytes(int field, byte[] value) {
        varint(out, ((long) field << 3) | 2);
        varint(out, value.length);
        out.write(value, 0, value.length);
        return this;
    }

    Pb str(int field, String value) {
        return bytes(field, value.getBytes(StandardCharsets.UTF_8));
    }

    Pb msg(int field, Pb value) {
        return bytes(field, value.toBytes());
    }

    byte[] toBytes() {
        return out.toByteArray();
    }

    /** Wysyla wiadomosc poprzedzona jej dlugoscia, jednym zapisem. */
    void writeTo(OutputStream stream) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        varint(frame, out.size());
        out.writeTo(frame);
        stream.write(frame.toByteArray());
        stream.flush();
    }

    private static void varint(ByteArrayOutputStream o, long v) {
        while ((v & ~0x7FL) != 0) {
            o.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        o.write((int) v);
    }

    static byte[] readFrame(InputStream in) throws IOException {
        long len = 0;
        for (int shift = 0; ; shift += 7) {
            int b = in.read();
            if (b < 0) throw new EOFException();
            if (shift > 28) throw new IOException("Bledna dlugosc ramki");
            len |= (long) (b & 0x7F) << shift;
            if (b < 0x80) break;
        }
        if (len > MAX_FRAME) throw new IOException("Za duza ramka");
        byte[] data = new byte[(int) len];
        int pos = 0;
        while (pos < data.length) {
            int n = in.read(data, pos, data.length - pos);
            if (n < 0) throw new EOFException();
            pos += n;
        }
        return data;
    }

    /** Czyta kolejne pola wiadomosci: while (r.next()) { r.field ... } */
    static final class Reader {
        private final byte[] data;
        private int pos;
        int field;
        long num;
        byte[] bytes = new byte[0];

        Reader(byte[] data) {
            this.data = data;
        }

        boolean next() throws IOException {
            if (pos >= data.length) return false;
            long tag = varint();
            field = (int) (tag >>> 3);
            num = 0;
            bytes = new byte[0];
            switch ((int) (tag & 7)) {
                case 0: num = varint(); break;
                case 1: skip(8); break;
                case 2: {
                    long len = varint();
                    if (len < 0 || len > data.length - pos) throw new EOFException();
                    bytes = new byte[(int) len];
                    System.arraycopy(data, pos, bytes, 0, bytes.length);
                    pos += bytes.length;
                    break;
                }
                case 5: skip(4); break;
                default: throw new IOException("Nieznany typ pola");
            }
            return true;
        }

        private void skip(int n) throws IOException {
            if (n > data.length - pos) throw new EOFException();
            pos += n;
        }

        private long varint() throws IOException {
            long v = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (pos >= data.length) throw new EOFException();
                byte b = data[pos++];
                v |= (long) (b & 0x7F) << shift;
                if (b >= 0) return v;
            }
            throw new IOException("Bledna liczba");
        }
    }
}
