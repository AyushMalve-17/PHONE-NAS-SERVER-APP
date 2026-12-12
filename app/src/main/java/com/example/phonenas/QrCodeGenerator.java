package com.example.phonenas;

import android.graphics.Bitmap;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Pure-Java ISO/IEC 18004 QR Code (Model 2, Byte mode, Error Correction Level M, Versions 1-10)
 * generator with zero external dependencies.
 */
public final class QrCodeGenerator {

    // Total data codewords (capacity) and EC codewords per block for Versions 1..10 at EC Level M.
    private static final int[] TOTAL_CODEWORDS = {
            0, 26, 44, 70, 100, 134, 172, 196, 242, 292, 346
    };
    private static final int[] EC_CODEWORDS_PER_BLOCK = {
            0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26
    };
    private static final int[] GROUP1_BLOCKS = {
            0, 1, 1, 1, 2, 2, 4, 4, 2, 3, 4
    };
    private static final int[] GROUP1_DATA_CW = {
            0, 16, 28, 44, 32, 43, 27, 31, 38, 36, 43
    };
    private static final int[] GROUP2_BLOCKS = {
            0, 0, 0, 0, 0, 0, 0, 0, 2, 2, 1
    };
    private static final int[] GROUP2_DATA_CW = {
            0, 0, 0, 0, 0, 0, 0, 0, 39, 37, 44
    };

    private static final int[][] ALIGNMENT_POSITIONS = {
            {},
            {},
            {6, 18},
            {6, 22},
            {6, 26},
            {6, 30},
            {6, 34},
            {6, 22, 38},
            {6, 24, 42},
            {6, 26, 46},
            {6, 28, 50}
    };

    // GF(256) log / exp tables with primitive polynomial 0x11D.
    private static final int[] GF_EXP = new int[512];
    private static final int[] GF_LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            GF_EXP[i] = x;
            GF_LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) {
                x ^= 0x11D;
            }
        }
        for (int i = 255; i < 512; i++) {
            GF_EXP[i] = GF_EXP[i - 255];
        }
    }

    private QrCodeGenerator() {
    }

    /**
     * Generates a crisp black-on-white QR code Bitmap (with a 4-module quiet zone) for {@code text}.
     */
    public static Bitmap encodeToBitmap(String text, int targetSizePx) {
        boolean[][] matrix = encode(text);
        int size = matrix.length;
        int quietZone = 4;
        int totalModules = size + quietZone * 2;
        int scale = Math.max(4, targetSizePx / totalModules);
        int imgSize = totalModules * scale;

        int[] pixels = new int[imgSize * imgSize];
        Arrays.fill(pixels, 0xFFFFFFFF);

        for (int r = 0; r < size; r++) {
            int yStart = (r + quietZone) * scale;
            for (int c = 0; c < size; c++) {
                if (matrix[r][c]) {
                    int xStart = (c + quietZone) * scale;
                    for (int dy = 0; dy < scale; dy++) {
                        int rowOffset = (yStart + dy) * imgSize + xStart;
                        Arrays.fill(pixels, rowOffset, rowOffset + scale, 0xFF000000);
                    }
                }
            }
        }

        Bitmap bitmap = Bitmap.createBitmap(imgSize, imgSize, Bitmap.Config.ARGB_8888);
        bitmap.setPixels(pixels, 0, imgSize, 0, 0, imgSize, imgSize);
        return bitmap;
    }

    /**
     * Encodes {@code text} into a square QR module matrix ({@code true} = dark, {@code false} = light).
     */
    public static boolean[][] encode(String text) {
        if (text == null || text.isEmpty()) {
            throw new IllegalArgumentException("QR text must not be empty");
        }
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        int version = selectVersion(payload.length);
        int totalDataCw = GROUP1_BLOCKS[version] * GROUP1_DATA_CW[version]
                + GROUP2_BLOCKS[version] * GROUP2_DATA_CW[version];

        byte[] dataCodewords = buildDataCodewords(payload, version, totalDataCw);
        byte[] finalCodewords = interleaveWithEc(dataCodewords, version);

        int size = 17 + 4 * version;
        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunction = new boolean[size][size];

        drawFunctionPatterns(modules, isFunction, version);
        drawCodewords(modules, isFunction, finalCodewords);

        int bestMask = 0;
        int lowestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            applyMask(modules, isFunction, mask);
            drawFormatBits(modules, mask);
            int penalty = computePenalty(modules);
            if (penalty < lowestPenalty) {
                lowestPenalty = penalty;
                bestMask = mask;
            }
            applyMask(modules, isFunction, mask); // revert mask
        }

        applyMask(modules, isFunction, bestMask);
        drawFormatBits(modules, bestMask);
        return modules;
    }

    private static int selectVersion(int byteLength) {
        for (int v = 1; v <= 10; v++) {
            int headerBits = 4 + (v >= 10 ? 16 : 8);
            int dataBitsCapacity = (GROUP1_BLOCKS[v] * GROUP1_DATA_CW[v]
                    + GROUP2_BLOCKS[v] * GROUP2_DATA_CW[v]) * 8;
            if (headerBits + byteLength * 8 <= dataBitsCapacity) {
                return v;
            }
        }
        throw new IllegalArgumentException("Text too long for QR Version 1-10 M (" + byteLength + " bytes)");
    }

    private static byte[] buildDataCodewords(byte[] payload, int version, int totalDataCw) {
        int bitCapacity = totalDataCw * 8;
        int[] bits = new int[bitCapacity];
        int bitPos = 0;

        // Mode indicator: Byte = 0100
        bitPos = appendBits(bits, bitPos, 0b0100, 4);
        // Character count indicator: 8 bits for V1-V9, 16 bits for V10+
        int countBits = version >= 10 ? 16 : 8;
        bitPos = appendBits(bits, bitPos, payload.length, countBits);

        for (byte b : payload) {
            bitPos = appendBits(bits, bitPos, b & 0xFF, 8);
        }

        // Terminator (up to 4 zero bits)
        int terminator = Math.min(4, bitCapacity - bitPos);
        bitPos += terminator;

        // Pad to byte boundary
        while (bitPos % 8 != 0) {
            bitPos++;
        }

        byte[] codewords = new byte[totalDataCw];
        for (int i = 0; i < bitPos / 8; i++) {
            int val = 0;
            for (int b = 0; b < 8; b++) {
                val = (val << 1) | bits[i * 8 + b];
            }
            codewords[i] = (byte) val;
        }

        // Alternating pad codewords 0xEC, 0x11
        for (int i = bitPos / 8; i < totalDataCw; i++) {
            codewords[i] = (byte) (((i - bitPos / 8) % 2 == 0) ? 0xEC : 0x11);
        }
        return codewords;
    }

    private static int appendBits(int[] buffer, int pos, int value, int length) {
        for (int i = length - 1; i >= 0; i--) {
            buffer[pos++] = (value >>> i) & 1;
        }
        return pos;
    }

    private static byte[] interleaveWithEc(byte[] data, int version) {
        int g1 = GROUP1_BLOCKS[version];
        int g1Len = GROUP1_DATA_CW[version];
        int g2 = GROUP2_BLOCKS[version];
        int g2Len = GROUP2_DATA_CW[version];
        int totalBlocks = g1 + g2;
        int ecLen = EC_CODEWORDS_PER_BLOCK[version];

        byte[][] dataBlocks = new byte[totalBlocks][];
        byte[][] ecBlocks = new byte[totalBlocks][];
        int[] rsDivisor = buildRsGenerator(ecLen);

        int offset = 0;
        for (int i = 0; i < totalBlocks; i++) {
            int len = i < g1 ? g1Len : g2Len;
            dataBlocks[i] = Arrays.copyOfRange(data, offset, offset + len);
            ecBlocks[i] = computeRsRemainder(dataBlocks[i], rsDivisor);
            offset += len;
        }

        byte[] result = new byte[TOTAL_CODEWORDS[version]];
        int out = 0;
        int maxDataLen = Math.max(g1Len, g2Len);
        for (int col = 0; col < maxDataLen; col++) {
            for (int b = 0; b < totalBlocks; b++) {
                if (col < dataBlocks[b].length) {
                    result[out++] = dataBlocks[b][col];
                }
            }
        }
        for (int col = 0; col < ecLen; col++) {
            for (int b = 0; b < totalBlocks; b++) {
                result[out++] = ecBlocks[b][col];
            }
        }
        return result;
    }

    private static int[] buildRsGenerator(int degree) {
        int[] poly = new int[degree];
        poly[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                poly[j] = gfMul(poly[j], root);
                if (j + 1 < degree) {
                    poly[j] ^= poly[j + 1];
                }
            }
            root = gfMul(root, 0x02);
        }
        return poly;
    }

    private static byte[] computeRsRemainder(byte[] data, int[] divisor) {
        int ecLen = divisor.length;
        int[] rem = new int[ecLen];
        for (byte b : data) {
            int factor = (b & 0xFF) ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, ecLen - 1);
            rem[ecLen - 1] = 0;
            for (int j = 0; j < ecLen; j++) {
                rem[j] ^= gfMul(divisor[j], factor);
            }
        }
        byte[] ec = new byte[ecLen];
        for (int i = 0; i < ecLen; i++) {
            ec[i] = (byte) rem[i];
        }
        return ec;
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) {
            return 0;
        }
        return GF_EXP[GF_LOG[a] + GF_LOG[b]];
    }

    private static void drawFunctionPatterns(boolean[][] modules, boolean[][] isFunction, int version) {
        int size = modules.length;

        // Timing patterns
        for (int i = 0; i < size; i++) {
            setFunctionModule(modules, isFunction, 6, i, i % 2 == 0);
            setFunctionModule(modules, isFunction, i, 6, i % 2 == 0);
        }

        // Three finder patterns + separators
        drawFinderPattern(modules, isFunction, 3, 3);
        drawFinderPattern(modules, isFunction, 3, size - 4);
        drawFinderPattern(modules, isFunction, size - 4, 3);

        // Alignment patterns
        int[] pos = ALIGNMENT_POSITIONS[version];
        for (int i = 0; i < pos.length; i++) {
            for (int j = 0; j < pos.length; j++) {
                boolean nearTopLeft = i == 0 && j == 0;
                boolean nearTopRight = i == 0 && j == pos.length - 1;
                boolean nearBottomLeft = i == pos.length - 1 && j == 0;
                if (!nearTopLeft && !nearTopRight && !nearBottomLeft) {
                    drawAlignmentPattern(modules, isFunction, pos[i], pos[j]);
                }
            }
        }

        // Dark module
        setFunctionModule(modules, isFunction, 4 * version + 9, 8, true);

        // Reserve format information areas (filled during mask evaluation)
        for (int i = 0; i <= 8; i++) {
            if (i != 6) {
                isFunction[8][i] = true;
                isFunction[i][8] = true;
            }
        }
        for (int i = size - 8; i < size; i++) {
            isFunction[8][i] = true;
        }
        for (int i = size - 7; i < size; i++) {
            isFunction[i][8] = true;
        }

        // Version information for V7+
        if (version >= 7) {
            drawVersionBits(modules, isFunction, version);
        }
    }

    private static void drawFinderPattern(boolean[][] modules, boolean[][] isFunction, int centerR, int centerC) {
        int size = modules.length;
        for (int dr = -4; dr <= 4; dr++) {
            for (int dc = -4; dc <= 4; dc++) {
                int r = centerR + dr;
                int c = centerC + dc;
                if (r >= 0 && r < size && c >= 0 && c < size) {
                    int dist = Math.max(Math.abs(dr), Math.abs(dc));
                    boolean dark = dist != 2 && dist != 4;
                    setFunctionModule(modules, isFunction, r, c, dark);
                }
            }
        }
    }

    private static void drawAlignmentPattern(boolean[][] modules, boolean[][] isFunction, int centerR, int centerC) {
        for (int dr = -2; dr <= 2; dr++) {
            for (int dc = -2; dc <= 2; dc++) {
                int dist = Math.max(Math.abs(dr), Math.abs(dc));
                setFunctionModule(modules, isFunction, centerR + dr, centerC + dc, dist != 1);
            }
        }
    }

    private static void drawVersionBits(boolean[][] modules, boolean[][] isFunction, int version) {
        int rem = version;
        for (int i = 0; i < 12; i++) {
            rem = (rem << 1) ^ (((rem >>> 11) & 1) * 0x1F25);
        }
        int bits = (version << 12) | rem;
        int size = modules.length;
        for (int i = 0; i < 18; i++) {
            boolean dark = ((bits >>> i) & 1) != 0;
            int a = size - 11 + (i % 3);
            int b = i / 3;
            setFunctionModule(modules, isFunction, a, b, dark);
            setFunctionModule(modules, isFunction, b, a, dark);
        }
    }

    private static void drawFormatBits(boolean[][] modules, int mask) {
        // EC Level M = 00
        int data = mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ (((rem >>> 9) & 1) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;
        int size = modules.length;

        // Top-left copy (MSB bit 14 at (8,0) down to LSB bit 0 at (0,8))
        for (int i = 0; i <= 5; i++) {
            modules[8][i] = ((bits >>> (14 - i)) & 1) != 0;
        }
        modules[8][7] = ((bits >>> 8) & 1) != 0;
        modules[8][8] = ((bits >>> 7) & 1) != 0;
        modules[7][8] = ((bits >>> 6) & 1) != 0;
        for (int i = 0; i <= 5; i++) {
            modules[i][8] = ((bits >>> i) & 1) != 0;
        }

        // Bottom-left and top-right copy (MSB bit 14 at (size-1,8) down to LSB bit 0 at (8,size-1))
        for (int i = 0; i < 7; i++) {
            modules[size - 1 - i][8] = ((bits >>> (14 - i)) & 1) != 0;
        }
        for (int i = 0; i < 8; i++) {
            modules[8][size - 8 + i] = ((bits >>> (7 - i)) & 1) != 0;
        }
    }

    private static void drawCodewords(boolean[][] modules, boolean[][] isFunction, byte[] codewords) {
        int size = modules.length;
        int bitIndex = 0;
        int totalBits = codewords.length * 8;

        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int c = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int r = upward ? size - 1 - vert : vert;
                    if (!isFunction[r][c] && bitIndex < totalBits) {
                        int byteVal = codewords[bitIndex >>> 3] & 0xFF;
                        modules[r][c] = ((byteVal >>> (7 - (bitIndex & 7))) & 1) != 0;
                        bitIndex++;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] modules, boolean[][] isFunction, int mask) {
        int size = modules.length;
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (!isFunction[r][c] && isMaskBitSet(mask, r, c)) {
                    modules[r][c] = !modules[r][c];
                }
            }
        }
    }

    private static boolean isMaskBitSet(int mask, int r, int c) {
        switch (mask) {
            case 0: return (r + c) % 2 == 0;
            case 1: return r % 2 == 0;
            case 2: return c % 3 == 0;
            case 3: return (r + c) % 3 == 0;
            case 4: return (r / 2 + c / 3) % 2 == 0;
            case 5: return (r * c) % 2 + (r * c) % 3 == 0;
            case 6: return ((r * c) % 2 + (r * c) % 3) % 2 == 0;
            case 7: return ((r + c) % 2 + (r * c) % 3) % 2 == 0;
            default: throw new IllegalArgumentException("Invalid mask: " + mask);
        }
    }

    private static int computePenalty(boolean[][] modules) {
        int size = modules.length;
        int penalty = 0;

        // Rule 1 & Rule 3 across rows and columns
        for (int r = 0; r < size; r++) {
            int runRow = 0;
            int runCol = 0;
            boolean lastRow = false;
            boolean lastCol = false;
            for (int c = 0; c < size; c++) {
                if (c == 0 || modules[r][c] != lastRow) {
                    lastRow = modules[r][c];
                    runRow = 1;
                } else {
                    runRow++;
                    if (runRow == 5) {
                        penalty += 3;
                    } else if (runRow > 5) {
                        penalty += 1;
                    }
                }

                if (c == 0 || modules[c][r] != lastCol) {
                    lastCol = modules[c][r];
                    runCol = 1;
                } else {
                    runCol++;
                    if (runCol == 5) {
                        penalty += 3;
                    } else if (runCol > 5) {
                        penalty += 1;
                    }
                }

                if (c <= size - 11) {
                    if (matchesFinderLikePattern(modules, r, c, true)) {
                        penalty += 40;
                    }
                    if (matchesFinderLikePattern(modules, c, r, false)) {
                        penalty += 40;
                    }
                }
            }
        }

        // Rule 2: 2x2 blocks
        for (int r = 0; r < size - 1; r++) {
            for (int c = 0; c < size - 1; c++) {
                boolean color = modules[r][c];
                if (color == modules[r][c + 1]
                        && color == modules[r + 1][c]
                        && color == modules[r + 1][c + 1]) {
                    penalty += 3;
                }
            }
        }

        // Rule 4: Dark module ratio
        int darkCount = 0;
        for (boolean[] row : modules) {
            for (boolean cell : row) {
                if (cell) {
                    darkCount++;
                }
            }
        }
        int total = size * size;
        int k = Math.abs(darkCount * 20 - total * 10) / total;
        penalty += k * 10;

        return penalty;
    }

    private static boolean matchesFinderLikePattern(boolean[][] m, int r, int c, boolean horizontal) {
        // 1:1:3:1:1 preceded or followed by 4 light modules (total 11 modules)
        boolean p0 = get(m, r, c, 0, horizontal);
        boolean p1 = get(m, r, c, 1, horizontal);
        boolean p2 = get(m, r, c, 2, horizontal);
        boolean p3 = get(m, r, c, 3, horizontal);
        boolean p4 = get(m, r, c, 4, horizontal);
        boolean p5 = get(m, r, c, 5, horizontal);
        boolean p6 = get(m, r, c, 6, horizontal);
        boolean p7 = get(m, r, c, 7, horizontal);
        boolean p8 = get(m, r, c, 8, horizontal);
        boolean p9 = get(m, r, c, 9, horizontal);
        boolean p10 = get(m, r, c, 10, horizontal);

        boolean patternA = p0 && !p1 && p2 && p3 && p4 && !p5 && p6 && !p7 && !p8 && !p9 && !p10;
        boolean patternB = !p0 && !p1 && !p2 && !p3 && p4 && !p5 && p6 && p7 && p8 && !p9 && p10;
        return patternA || patternB;
    }

    private static boolean get(boolean[][] m, int r, int c, int offset, boolean horizontal) {
        return horizontal ? m[r][c + offset] : m[r + offset][c];
    }

    private static void setFunctionModule(boolean[][] modules, boolean[][] isFunction, int r, int c, boolean dark) {
        modules[r][c] = dark;
        isFunction[r][c] = true;
    }
}
