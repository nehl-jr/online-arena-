package org.ppsspp.ppsspp;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.Inflater;

/**
 * Pure-Java ISO9660 / CISO thumbnail extractor.
 * Extracts PSP_GAME/ICON0.PNG (falling back to PSP_GAME/PIC1.PNG) directly
 * from a content:// Uri, caches it in cacheDir, and returns a base64 data URI.
 */
public final class IsoThumbnailExtractor {
    private static final int ISO_SECTOR_SIZE = 2048;

    private IsoThumbnailExtractor() {}

    public static String loadOrExtractDataUri(Context context, Uri uri) {
        if (context == null || uri == null) {
            return "";
        }
        File cacheDir = new File(context.getCacheDir(), "oa_thumbs");
        if (!cacheDir.exists()) {
            cacheDir.mkdirs();
        }
        String key = Integer.toHexString(uri.toString().hashCode()) + ".png";
        File cached = new File(cacheDir, key);
        byte[] pngBytes = null;

        if (cached.isFile() && cached.length() > 0) {
            pngBytes = readFileBytes(cached);
        }
        if (pngBytes == null || pngBytes.length == 0) {
            pngBytes = extractIconBytes(context, uri);
            if (pngBytes != null && pngBytes.length > 0) {
                try (FileOutputStream fos = new FileOutputStream(cached)) {
                    fos.write(pngBytes);
                } catch (IOException ignored) {
                }
            }
        }
        if (pngBytes == null || pngBytes.length == 0) {
            return "";
        }
        return "data:image/png;base64," + Base64.encodeToString(pngBytes, Base64.NO_WRAP);
    }

    private static byte[] readFileBytes(File f) {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int r;
            while ((r = fis.read(buf)) != -1) {
                bos.write(buf, 0, r);
            }
            return bos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    private static byte[] extractIconBytes(Context context, Uri uri) {
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) {
                return null;
            }
            try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor())) {
                FileChannel ch = fis.getChannel();
                byte[] header = readExact(ch, 0, 24);
                if (header == null) {
                    return null;
                }
                SectorSource source;
                if (header[0] == 'C' && header[1] == 'I' && header[2] == 'S' && header[3] == 'O') {
                    source = new CisoSource(ch, header);
                } else {
                    source = new RawIsoSource(ch);
                }
                return findPspGameIcon(source);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private static byte[] findPspGameIcon(SectorSource src) throws IOException {
        byte[] pvd = src.readSectors(16, 1);
        if (pvd == null || pvd.length < 190) {
            return null;
        }
        if (pvd[0] != 1 || pvd[1] != 'C' || pvd[2] != 'D' || pvd[3] != '0' || pvd[4] != '0' || pvd[5] != '1') {
            return null;
        }
        int rootLba = le32(pvd, 156 + 2);
        int rootSize = le32(pvd, 156 + 10);
        DirEntry pspGame = findEntry(src, rootLba, rootSize, "PSP_GAME");
        if (pspGame == null || !pspGame.isDir) {
            return null;
        }

        DirEntry icon = findEntry(src, pspGame.lba, pspGame.size, "ICON0.PNG");
        if (icon == null || icon.isDir || icon.size <= 0 || icon.size > 4 * 1024 * 1024) {
            icon = findEntry(src, pspGame.lba, pspGame.size, "PIC1.PNG");
        }
        if (icon == null || icon.isDir || icon.size <= 0 || icon.size > 6 * 1024 * 1024) {
            return null;
        }
        int sectors = (icon.size + ISO_SECTOR_SIZE - 1) / ISO_SECTOR_SIZE;
        byte[] raw = src.readSectors(icon.lba, sectors);
        if (raw == null || raw.length < icon.size) {
            return null;
        }
        byte[] out = new byte[icon.size];
        System.arraycopy(raw, 0, out, 0, icon.size);
        return out;
    }

    private static DirEntry findEntry(SectorSource src, int dirLba, int dirSize, String targetName) throws IOException {
        int sectors = Math.max(1, (dirSize + ISO_SECTOR_SIZE - 1) / ISO_SECTOR_SIZE);
        byte[] data = src.readSectors(dirLba, sectors);
        if (data == null) {
            return null;
        }
        int offset = 0;
        String targetUpper = targetName.toUpperCase(Locale.US);
        while (offset < data.length) {
            int recLen = data[offset] & 0xFF;
            if (recLen == 0) {
                int nextSector = ((offset / ISO_SECTOR_SIZE) + 1) * ISO_SECTOR_SIZE;
                if (nextSector >= data.length) {
                    break;
                }
                offset = nextSector;
                continue;
            }
            if (offset + recLen > data.length || recLen < 34) {
                break;
            }
            int nameLen = data[offset + 32] & 0xFF;
            if (offset + 33 + nameLen <= data.length && nameLen > 0) {
                String name = new String(data, offset + 33, nameLen, StandardCharsets.US_ASCII);
                int semi = name.indexOf(';');
                if (semi >= 0) {
                    name = name.substring(0, semi);
                }
                if (name.toUpperCase(Locale.US).equals(targetUpper)) {
                    int lba = le32(data, offset + 2);
                    int size = le32(data, offset + 10);
                    boolean isDir = (data[offset + 25] & 0x02) != 0;
                    return new DirEntry(lba, size, isDir);
                }
            }
            offset += recLen;
        }
        return null;
    }

    private static int le32(byte[] buf, int off) {
        return (buf[off] & 0xFF)
                | ((buf[off + 1] & 0xFF) << 8)
                | ((buf[off + 2] & 0xFF) << 16)
                | ((buf[off + 3] & 0xFF) << 24);
    }

    private static byte[] readExact(FileChannel ch, long pos, int len) throws IOException {
        ByteBuffer bb = ByteBuffer.allocate(len);
        long cur = pos;
        while (bb.hasRemaining()) {
            int r = ch.read(bb, cur);
            if (r < 0) {
                return null;
            }
            cur += r;
        }
        return bb.array();
    }

    private static final class DirEntry {
        final int lba;
        final int size;
        final boolean isDir;

        DirEntry(int lba, int size, boolean isDir) {
            this.lba = lba;
            this.size = size;
            this.isDir = isDir;
        }
    }

    private interface SectorSource {
        byte[] readSectors(int lba, int count) throws IOException;
    }

    private static final class RawIsoSource implements SectorSource {
        private final FileChannel ch;

        RawIsoSource(FileChannel ch) {
            this.ch = ch;
        }

        @Override
        public byte[] readSectors(int lba, int count) throws IOException {
            return readExact(ch, (long) lba * ISO_SECTOR_SIZE, count * ISO_SECTOR_SIZE);
        }
    }

    private static final class CisoSource implements SectorSource {
        private final FileChannel ch;
        private final int blockSize;
        private final int align;
        private final int[] index;

        CisoSource(FileChannel ch, byte[] header) throws IOException {
            this.ch = ch;
            ByteBuffer hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            long totalBytes = hb.getLong(8);
            this.blockSize = hb.getInt(16);
            this.align = header[21] & 0xFF;
            int totalBlocks = (int) ((totalBytes + blockSize - 1) / blockSize);
            byte[] idxBytes = readExact(ch, 24, (totalBlocks + 1) * 4);
            if (idxBytes == null) {
                throw new IOException("Truncated CISO index");
            }
            this.index = new int[totalBlocks + 1];
            ByteBuffer ib = ByteBuffer.wrap(idxBytes).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < index.length; i++) {
                index[i] = ib.getInt();
            }
        }

        @Override
        public byte[] readSectors(int lba, int count) throws IOException {
            if (blockSize != ISO_SECTOR_SIZE) {
                return null;
            }
            byte[] out = new byte[count * ISO_SECTOR_SIZE];
            for (int i = 0; i < count; i++) {
                int blk = lba + i;
                if (blk + 1 >= index.length) {
                    return null;
                }
                int rawIdx = index[blk];
                int nextIdx = index[blk + 1];
                boolean uncompressed = (rawIdx & 0x80000000) != 0;
                long off = (long) (rawIdx & 0x7FFFFFFF) << align;
                long nextOff = (long) (nextIdx & 0x7FFFFFFF) << align;
                int compLen = (int) Math.max(0, nextOff - off);
                if (compLen == 0) {
                    continue;
                }
                byte[] comp = readExact(ch, off, compLen);
                if (comp == null) {
                    return null;
                }
                if (uncompressed) {
                    System.arraycopy(comp, 0, out, i * ISO_SECTOR_SIZE, Math.min(comp.length, ISO_SECTOR_SIZE));
                } else {
                    Inflater inf = new Inflater(true);
                    try {
                        inf.setInput(comp);
                        inf.inflate(out, i * ISO_SECTOR_SIZE, ISO_SECTOR_SIZE);
                    } catch (Exception e) {
                        return null;
                    } finally {
                        inf.end();
                    }
                }
            }
            return out;
        }
    }
}
