#include <jni.h>
#include <unistd.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

namespace {

inline int clampi(int v, int lo, int hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline uint8_t clampU8(int v) {
    return static_cast<uint8_t>(v < 0 ? 0 : (v > 255 ? 255 : v));
}

// Catmull-Rom cubic 4-tap kernel evaluated at t in [0, 1]
inline float cubicSampleRow(const uint8_t* row, int width, int xCenter, float t) {
    const int x0 = clampi(xCenter - 1, 0, width - 1);
    const int x1 = clampi(xCenter, 0, width - 1);
    const int x2 = clampi(xCenter + 1, 0, width - 1);
    const int x3 = clampi(xCenter + 2, 0, width - 1);

    const float p0 = static_cast<float>(row[x0]);
    const float p1 = static_cast<float>(row[x1]);
    const float p2 = static_cast<float>(row[x2]);
    const float p3 = static_cast<float>(row[x3]);

    const float t2 = t * t;
    const float t3 = t2 * t;
    const float v = 0.5f * ((2.0f * p1) +
                            (-p0 + p2) * t +
                            (2.0f * p0 - 5.0f * p1 + 4.0f * p2 - p3) * t2 +
                            (-p0 + 3.0f * p1 - 3.0f * p2 + p3) * t3);
    return v < 0.0f ? 0.0f : (v > 255.0f ? 255.0f : v);
}

// ============================================================================
// ITU-T T.81 Baseline JFIF 4:2:0 Streaming JPEG Encoder (Zero Full-Image RAM)
// ============================================================================

constexpr uint8_t kZigZag[64] = {
     0,  1,  5,  6, 14, 15, 27, 28,
     2,  4,  7, 13, 16, 26, 29, 42,
     3,  8, 12, 17, 25, 30, 41, 43,
     9, 11, 18, 24, 31, 40, 44, 53,
    10, 19, 23, 32, 39, 45, 52, 54,
    20, 22, 33, 38, 46, 51, 55, 60,
    21, 34, 37, 47, 50, 56, 59, 61,
    35, 36, 48, 49, 57, 58, 62, 63
};

constexpr uint8_t kStdLuminanceQuant[64] = {
    16, 11, 10, 16,  24,  40,  51,  61,
    12, 12, 14, 19,  26,  58,  60,  55,
    14, 13, 16, 24,  40,  57,  69,  56,
    14, 17, 22, 29,  51,  87,  80,  62,
    18, 22, 37, 56,  68, 109, 103,  77,
    24, 35, 55, 64,  81, 104, 113,  92,
    49, 64, 78, 87, 103, 121, 120, 101,
    72, 92, 95, 98, 112, 100, 103,  99
};

constexpr uint8_t kStdChrominanceQuant[64] = {
    17, 18, 24, 47, 99, 99, 99, 99,
    18, 21, 26, 66, 99, 99, 99, 99,
    24, 26, 56, 99, 99, 99, 99, 99,
    47, 66, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99
};

constexpr uint8_t kDcLumBits[17] = { 0, 0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0 };
constexpr uint8_t kDcLumVals[12] = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11 };

constexpr uint8_t kDcChromBits[17] = { 0, 0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0 };
constexpr uint8_t kDcChromVals[12] = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11 };

constexpr uint8_t kAcLumBits[17] = { 0, 0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d };
constexpr uint8_t kAcLumVals[162] = {
    0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12,
    0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
    0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xa1, 0x08,
    0x23, 0x42, 0xb1, 0xc1, 0x15, 0x52, 0xd1, 0xf0,
    0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0a, 0x16,
    0x17, 0x18, 0x19, 0x1a, 0x25, 0x26, 0x27, 0x28,
    0x29, 0x2a, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39,
    0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
    0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59,
    0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
    0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79,
    0x7a, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89,
    0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98,
    0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7,
    0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6,
    0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3, 0xc4, 0xc5,
    0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4,
    0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda, 0xe1, 0xe2,
    0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea,
    0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
    0xf9, 0xfa
};

constexpr uint8_t kAcChromBits[17] = { 0, 0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77 };
constexpr uint8_t kAcChromVals[162] = {
    0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21,
    0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
    0x13, 0x22, 0x32, 0x81, 0x08, 0x14, 0x42, 0x91,
    0xa1, 0xb1, 0xc1, 0x09, 0x23, 0x33, 0x52, 0xf0,
    0x15, 0x62, 0x72, 0xd1, 0x0a, 0x16, 0x24, 0x34,
    0xe1, 0x25, 0xf1, 0x17, 0x18, 0x19, 0x1a, 0x26,
    0x27, 0x28, 0x29, 0x2a, 0x35, 0x36, 0x37, 0x38,
    0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48,
    0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58,
    0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68,
    0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78,
    0x79, 0x7a, 0x82, 0x83, 0x84, 0x85, 0x86, 0x87,
    0x88, 0x89, 0x8a, 0x92, 0x93, 0x94, 0x95, 0x96,
    0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5,
    0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4,
    0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3,
    0xc4, 0xc5, 0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2,
    0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda,
    0xe2, 0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9,
    0xea, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
    0xf9, 0xfa
};

struct HuffEntry {
    uint16_t code;
    uint8_t len;
};

class StreamingJpegWriter {
public:
    explicit StreamingJpegWriter(int fd, int quality)
        : fd_(fd), writeError_(false), bitBuf_(0), bitCount_(0) {
        buf_.reserve(65536);
        initQuantTables(quality);
        initDctBasis();
        buildHuffTable(kDcLumBits, kDcLumVals, dcLum_);
        buildHuffTable(kDcChromBits, kDcChromVals, dcChrom_);
        buildHuffTable(kAcLumBits, kAcLumVals, acLum_);
        buildHuffTable(kAcChromBits, kAcChromVals, acChrom_);
        dcPred_[0] = dcPred_[1] = dcPred_[2] = 0;
    }

    bool writeHeaders(int width, int height) {
        // SOI
        emitRawByte(0xFF); emitRawByte(0xD8);
        // APP0 JFIF 1.01
        const uint8_t app0[] = {
            0xFF, 0xE0, 0x00, 0x10,
            'J', 'F', 'I', 'F', 0x00,
            0x01, 0x01, 0x00,
            0x00, 0x01, 0x00, 0x01,
            0x00, 0x00
        };
        emitRawBytes(app0, sizeof(app0));

        // DQT Lum (0) + Chrom (1)
        writeDqt(0, qtLumNatural_);
        writeDqt(1, qtChromNatural_);

        // SOF0 4:2:0 YCbCr
        const uint8_t sof0[] = {
            0xFF, 0xC0, 0x00, 0x11, 0x08,
            static_cast<uint8_t>((height >> 8) & 0xFF), static_cast<uint8_t>(height & 0xFF),
            static_cast<uint8_t>((width >> 8) & 0xFF),  static_cast<uint8_t>(width & 0xFF),
            0x03,
            0x01, 0x22, 0x00,
            0x02, 0x11, 0x01,
            0x03, 0x11, 0x01
        };
        emitRawBytes(sof0, sizeof(sof0));

        // DHT x4
        writeDht(0x00, kDcLumBits, kDcLumVals, 12);
        writeDht(0x10, kAcLumBits, kAcLumVals, 162);
        writeDht(0x01, kDcChromBits, kDcChromVals, 12);
        writeDht(0x11, kAcChromBits, kAcChromVals, 162);

        // SOS
        const uint8_t sos[] = {
            0xFF, 0xDA, 0x00, 0x0C, 0x03,
            0x01, 0x00,
            0x02, 0x11,
            0x03, 0x11,
            0x00, 0x3F, 0x00
        };
        emitRawBytes(sos, sizeof(sos));
        return !writeError_;
    }

    void encodeMcuStrip(
        const uint8_t* yStrip,
        const uint8_t* cbStrip,
        const uint8_t* crStrip,
        int width,
        int stripRows
    ) {
        const int halfW = width / 2;
        const int halfStripRows = (stripRows + 1) / 2;

        float block[64];
        float tmp[64];
        int qCoeff[64];

        for (int mx = 0; mx < width; mx += 16) {
            // 4 Luminance 8x8 blocks (Y0: TL, Y1: TR, Y2: BL, Y3: BR)
            for (int by = 0; by < 2; ++by) {
                for (int bx = 0; bx < 2; ++bx) {
                    const int x0 = mx + bx * 8;
                    const int y0 = by * 8;
                    for (int r = 0; r < 8; ++r) {
                        const int sy = std::min(y0 + r, stripRows - 1);
                        const uint8_t* row = yStrip + static_cast<size_t>(sy) * static_cast<size_t>(width);
                        for (int c = 0; c < 8; ++c) {
                            const int sx = std::min(x0 + c, width - 1);
                            block[r * 8 + c] = static_cast<float>(row[sx]) - 128.0f;
                        }
                    }
                    encodeBlock(block, tmp, qCoeff, invQtLum_, dcLum_, acLum_, 0);
                }
            }

            // 1 Cb 8x8 block (2x2 subsampled -> 8x8 maps 16x16 luma MCU)
            const int cx0 = mx / 2;
            for (int r = 0; r < 8; ++r) {
                const int sy = std::min(r, halfStripRows - 1);
                const uint8_t* row = cbStrip + static_cast<size_t>(sy) * static_cast<size_t>(halfW);
                for (int c = 0; c < 8; ++c) {
                    const int sx = std::min(cx0 + c, halfW - 1);
                    block[r * 8 + c] = static_cast<float>(row[sx]) - 128.0f;
                }
            }
            encodeBlock(block, tmp, qCoeff, invQtChrom_, dcChrom_, acChrom_, 1);

            // 1 Cr 8x8 block
            for (int r = 0; r < 8; ++r) {
                const int sy = std::min(r, halfStripRows - 1);
                const uint8_t* row = crStrip + static_cast<size_t>(sy) * static_cast<size_t>(halfW);
                for (int c = 0; c < 8; ++c) {
                    const int sx = std::min(cx0 + c, halfW - 1);
                    block[r * 8 + c] = static_cast<float>(row[sx]) - 128.0f;
                }
            }
            encodeBlock(block, tmp, qCoeff, invQtChrom_, dcChrom_, acChrom_, 2);
        }
    }

    bool finish() {
        flushBits();
        emitRawByte(0xFF);
        emitRawByte(0xD9);
        flushBuffer();
        return !writeError_;
    }

private:
    int fd_;
    bool writeError_;
    std::vector<uint8_t> buf_;
    uint32_t bitBuf_;
    int bitCount_;
    uint8_t qtLumNatural_[64];
    uint8_t qtChromNatural_[64];
    float invQtLum_[64];
    float invQtChrom_[64];
    float dctM_[8][8];
    HuffEntry dcLum_[256];
    HuffEntry dcChrom_[256];
    HuffEntry acLum_[256];
    HuffEntry acChrom_[256];
    int dcPred_[3];

    void emitRawByte(uint8_t b) {
        if (writeError_) return;
        buf_.push_back(b);
        if (buf_.size() >= 65536) {
            flushBuffer();
        }
    }

    void emitRawBytes(const uint8_t* data, size_t len) {
        for (size_t i = 0; i < len; ++i) {
            emitRawByte(data[i]);
        }
    }

    void emitEntropyByte(uint8_t b) {
        emitRawByte(b);
        if (b == 0xFF) {
            emitRawByte(0x00);
        }
    }

    void flushBuffer() {
        if (buf_.empty() || writeError_) return;
        size_t sent = 0;
        while (sent < buf_.size()) {
            const ssize_t n = ::write(fd_, buf_.data() + sent, buf_.size() - sent);
            if (n <= 0) {
                writeError_ = true;
                break;
            }
            sent += static_cast<size_t>(n);
        }
        buf_.clear();
    }

    void putBits(uint32_t code, int len) {
        bitBuf_ = (bitBuf_ << len) | (code & ((1u << len) - 1u));
        bitCount_ += len;
        while (bitCount_ >= 8) {
            bitCount_ -= 8;
            emitEntropyByte(static_cast<uint8_t>((bitBuf_ >> bitCount_) & 0xFFu));
        }
    }

    void flushBits() {
        if (bitCount_ > 0) {
            const int pad = 8 - bitCount_;
            putBits((1u << pad) - 1u, pad);
        }
    }

    static int bitSize(int v) {
        int absV = v < 0 ? -v : v;
        int n = 0;
        while (absV > 0) {
            absV >>= 1;
            n++;
        }
        return n;
    }

    void initQuantTables(int quality) {
        const int q = clampi(quality, 1, 100);
        const int scale = (q < 50) ? (5000 / q) : (200 - 2 * q);
        for (int i = 0; i < 64; ++i) {
            const int minQ = (i == 0) ? 2 : 1;
            const int l = clampi((static_cast<int>(kStdLuminanceQuant[i]) * scale + 50) / 100, minQ, 255);
            const int c = clampi((static_cast<int>(kStdChrominanceQuant[i]) * scale + 50) / 100, minQ, 255);
            qtLumNatural_[i] = static_cast<uint8_t>(l);
            qtChromNatural_[i] = static_cast<uint8_t>(c);
            invQtLum_[i] = 1.0f / static_cast<float>(l);
            invQtChrom_[i] = 1.0f / static_cast<float>(c);
        }
    }

    void initDctBasis() {
        constexpr double kPi = 3.14159265358979323846;
        for (int u = 0; u < 8; ++u) {
            const double alpha = (u == 0) ? (1.0 / std::sqrt(2.0)) : 1.0;
            for (int x = 0; x < 8; ++x) {
                dctM_[u][x] = static_cast<float>(0.5 * alpha * std::cos(((2.0 * x + 1.0) * u * kPi) / 16.0));
            }
        }
    }

    static void buildHuffTable(const uint8_t* bits, const uint8_t* vals, HuffEntry* out) {
        std::memset(out, 0, sizeof(HuffEntry) * 256);
        uint32_t code = 0;
        int valIdx = 0;
        for (int len = 1; len <= 16; ++len) {
            const int count = bits[len];
            for (int i = 0; i < count; ++i) {
                const uint8_t sym = vals[valIdx++];
                out[sym].code = static_cast<uint16_t>(code);
                out[sym].len = static_cast<uint8_t>(len);
                code++;
            }
            code <<= 1;
        }
    }

    void writeDqt(uint8_t tableId, const uint8_t* naturalTable) {
        emitRawByte(0xFF); emitRawByte(0xDB);
        emitRawByte(0x00); emitRawByte(0x43); // 67 bytes
        emitRawByte(tableId & 0x0F);
        // kZigZag[natIdx] holds the zig-zag index for natural position natIdx, so invert:
        uint8_t zzOrder[64];
        for (int nat = 0; nat < 64; ++nat) {
            zzOrder[kZigZag[nat]] = naturalTable[nat];
        }
        emitRawBytes(zzOrder, 64);
    }

    void writeDht(uint8_t tcTh, const uint8_t* bits, const uint8_t* vals, int valCount) {
        const int length = 2 + 1 + 16 + valCount;
        emitRawByte(0xFF); emitRawByte(0xC4);
        emitRawByte(static_cast<uint8_t>((length >> 8) & 0xFF));
        emitRawByte(static_cast<uint8_t>(length & 0xFF));
        emitRawByte(tcTh);
        emitRawBytes(bits + 1, 16);
        emitRawBytes(vals, static_cast<size_t>(valCount));
    }

    void encodeBlock(
        const float* block,
        float* tmp,
        int* zzCoeff,
        const float* invQt,
        const HuffEntry* dcTable,
        const HuffEntry* acTable,
        int compIdx
    ) {
        // Horizontal 1D DCT
        for (int y = 0; y < 8; ++y) {
            const float* row = block + y * 8;
            for (int u = 0; u < 8; ++u) {
                const float* m = dctM_[u];
                tmp[y * 8 + u] = row[0] * m[0] + row[1] * m[1] + row[2] * m[2] + row[3] * m[3] +
                                 row[4] * m[4] + row[5] * m[5] + row[6] * m[6] + row[7] * m[7];
            }
        }
        // Vertical 1D DCT + Quantization + Zig-Zag reorder
        for (int v = 0; v < 8; ++v) {
            const float* mv = dctM_[v];
            for (int u = 0; u < 8; ++u) {
                const float val = tmp[0 * 8 + u] * mv[0] + tmp[1 * 8 + u] * mv[1] +
                                  tmp[2 * 8 + u] * mv[2] + tmp[3 * 8 + u] * mv[3] +
                                  tmp[4 * 8 + u] * mv[4] + tmp[5 * 8 + u] * mv[5] +
                                  tmp[6 * 8 + u] * mv[6] + tmp[7 * 8 + u] * mv[7];
                const int nat = v * 8 + u;
                const float qf = val * invQt[nat];
                const int qi = static_cast<int>(qf >= 0.0f ? (qf + 0.5f) : (qf - 0.5f));
                zzCoeff[kZigZag[nat]] = clampi(qi, -1023, 1023);
            }
        }

        // DC differential coding (keep diff within [-2047, 2047] for Annex K DC categories 0..11)
        const int dc = zzCoeff[0];
        const int diff = clampi(dc - dcPred_[compIdx], -2047, 2047);
        dcPred_[compIdx] += diff;

        if (diff == 0) {
            putBits(dcTable[0].code, dcTable[0].len);
        } else {
            const int s = bitSize(diff);
            const uint32_t mag = static_cast<uint32_t>(diff < 0 ? (diff - 1) : diff);
            putBits(dcTable[s].code, dcTable[s].len);
            putBits(mag, s);
        }

        // AC run-length Huffman coding
        int lastNz = 0;
        for (int k = 63; k >= 1; --k) {
            if (zzCoeff[k] != 0) {
                lastNz = k;
                break;
            }
        }
        if (lastNz == 0) {
            putBits(acTable[0x00].code, acTable[0x00].len); // EOB
            return;
        }

        int zeroRun = 0;
        for (int k = 1; k <= lastNz; ++k) {
            const int coeff = zzCoeff[k];
            if (coeff == 0) {
                zeroRun++;
            } else {
                while (zeroRun >= 16) {
                    putBits(acTable[0xF0].code, acTable[0xF0].len); // ZRL
                    zeroRun -= 16;
                }
                const int s = bitSize(coeff);
                const uint8_t sym = static_cast<uint8_t>((zeroRun << 4) | s);
                const uint32_t mag = static_cast<uint32_t>(coeff < 0 ? (coeff - 1) : coeff);
                putBits(acTable[sym].code, acTable[sym].len);
                putBits(mag, s);
                zeroRun = 0;
            }
        }
        if (lastNz < 63) {
            putBits(acTable[0x00].code, acTable[0x00].len); // EOB
        }
    }
};

} // namespace

// ============================================================================
// Public JNI Entry Points
// ============================================================================

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeSuperRes108MpNv21(
    JNIEnv* env,
    jclass /* clazz */,
    jobjectArray framesArray,
    jintArray shiftsDxDy,
    jint frameCount,
    jint srcW,
    jint srcH,
    jint dstW,
    jint dstH,
    jfloat sharpenStrength,
    jbyteArray outNv21
) {
    if (!framesArray || !outNv21 || frameCount < 1 || srcW < 64 || srcH < 64 || dstW < srcW || dstH < srcH) {
        return JNI_FALSE;
    }

    const int safeFrames = std::min(static_cast<int>(frameCount), 4);
    if (env->GetArrayLength(framesArray) < safeFrames) return JNI_FALSE;

    const size_t srcNv21Size = static_cast<size_t>(srcW) * static_cast<size_t>(srcH) * 3 / 2;
    const size_t dstYSize = static_cast<size_t>(dstW) * static_cast<size_t>(dstH);
    const size_t dstNv21Size = dstYSize + dstYSize / 2;
    if (static_cast<size_t>(env->GetArrayLength(outNv21)) < dstNv21Size) {
        return JNI_FALSE;
    }

    std::vector<jbyteArray> frameRefs(safeFrames, nullptr);
    std::vector<int> shiftDx(safeFrames, 0);
    std::vector<int> shiftDy(safeFrames, 0);

    for (int f = 0; f < safeFrames; ++f) {
        auto arr = static_cast<jbyteArray>(env->GetObjectArrayElement(framesArray, f));
        if (!arr || static_cast<size_t>(env->GetArrayLength(arr)) < srcNv21Size) {
            return JNI_FALSE;
        }
        frameRefs[f] = arr;
    }

    if (shiftsDxDy && env->GetArrayLength(shiftsDxDy) >= safeFrames * 2) {
        std::vector<jint> rawShifts(static_cast<size_t>(safeFrames) * 2);
        env->GetIntArrayRegion(shiftsDxDy, 0, safeFrames * 2, rawShifts.data());
        for (int f = 0; f < safeFrames; ++f) {
            shiftDx[f] = clampi(rawShifts[f * 2], -48, 48);
            shiftDy[f] = clampi(rawShifts[f * 2 + 1], -48, 48);
        }
    }

    constexpr int SRC_STRIP_H = 48;
    constexpr int PAD = 3;
    const int stripStrideY = SRC_STRIP_H + 2 * PAD;

    std::vector<uint8_t> refStrip(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));
    std::vector<uint8_t> movStrip(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));
    std::vector<uint16_t> accumY(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));
    std::vector<uint16_t> weightY(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));
    std::vector<uint8_t> fusedStrip(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));

    const float scaleX = static_cast<float>(srcW) / static_cast<float>(dstW);
    const float scaleY = static_cast<float>(srcH) / static_cast<float>(dstH);
    const float clampedSharpen = std::max(0.0f, std::min(1.0f, static_cast<float>(sharpenStrength)));

    const int maxOutRowsPerStrip = (SRC_STRIP_H * dstH + srcH - 1) / srcH + 4;
    std::vector<uint8_t> outYStrip(static_cast<size_t>(maxOutRowsPerStrip) * static_cast<size_t>(dstW));

    for (int syStart = 0; syStart < srcH; syStart += SRC_STRIP_H) {
        const int syEnd = std::min(syStart + SRC_STRIP_H, srcH);
        const int loadStart = std::max(0, syStart - PAD);
        const int loadEnd = std::min(srcH, syEnd + PAD);
        const int loadRows = loadEnd - loadStart;
        const size_t loadBytes = static_cast<size_t>(loadRows) * static_cast<size_t>(srcW);

        env->GetByteArrayRegion(
            frameRefs[0],
            static_cast<jsize>(loadStart) * static_cast<jsize>(srcW),
            static_cast<jsize>(loadBytes),
            reinterpret_cast<jbyte*>(refStrip.data())
        );

        for (size_t i = 0; i < loadBytes; ++i) {
            accumY[i] = static_cast<uint16_t>(refStrip[i]) * 4u;
            weightY[i] = 4u;
        }

        for (int f = 1; f < safeFrames; ++f) {
            const int dx = shiftDx[f];
            const int dy = shiftDy[f];
            for (int r = 0; r < loadRows; ++r) {
                const int srcRow = clampi(loadStart + r + dy, 0, srcH - 1);
                env->GetByteArrayRegion(
                    frameRefs[f],
                    static_cast<jsize>(srcRow) * static_cast<jsize>(srcW),
                    static_cast<jsize>(srcW),
                    reinterpret_cast<jbyte*>(movStrip.data() + static_cast<size_t>(r) * srcW)
                );
            }

            for (int r = 0; r < loadRows; ++r) {
                const uint8_t* refR = refStrip.data() + static_cast<size_t>(r) * srcW;
                const uint8_t* movR = movStrip.data() + static_cast<size_t>(r) * srcW;
                uint16_t* accR = accumY.data() + static_cast<size_t>(r) * srcW;
                uint16_t* wR = weightY.data() + static_cast<size_t>(r) * srcW;

                for (int x = 0; x < srcW; ++x) {
                    const int mx = clampi(x + dx, 0, srcW - 1);
                    const uint8_t rv = refR[x];
                    const uint8_t mv = movR[mx];
                    const int diff = std::abs(static_cast<int>(rv) - static_cast<int>(mv));
                    if (diff < 22) {
                        const uint16_t w = (diff < 8) ? 3u : 1u;
                        accR[x] += static_cast<uint16_t>(mv) * w;
                        wR[x] += w;
                    }
                }
            }
        }

        for (size_t i = 0; i < loadBytes; ++i) {
            fusedStrip[i] = static_cast<uint8_t>((accumY[i] + (weightY[i] >> 1)) / weightY[i]);
        }

        const int dyStart = static_cast<int>(std::ceil(static_cast<float>(syStart) / scaleY));
        const int dyEnd = (syEnd == srcH)
            ? dstH
            : std::min(dstH, static_cast<int>(std::ceil(static_cast<float>(syEnd) / scaleY)));
        const int outRows = std::max(0, dyEnd - dyStart);
        if (outRows == 0) continue;

        for (int oy = 0; oy < outRows; ++oy) {
            const int dstRowAbs = dyStart + oy;
            const float fy = (static_cast<float>(dstRowAbs) + 0.5f) * scaleY - 0.5f;
            const int iy = static_cast<int>(std::floor(fy));
            const float ty = fy - static_cast<float>(iy);

            const int r0 = clampi(iy - 1 - loadStart, 0, loadRows - 1);
            const int r1 = clampi(iy     - loadStart, 0, loadRows - 1);
            const int r2 = clampi(iy + 1 - loadStart, 0, loadRows - 1);
            const int r3 = clampi(iy + 2 - loadStart, 0, loadRows - 1);

            const uint8_t* pRow0 = fusedStrip.data() + static_cast<size_t>(r0) * srcW;
            const uint8_t* pRow1 = fusedStrip.data() + static_cast<size_t>(r1) * srcW;
            const uint8_t* pRow2 = fusedStrip.data() + static_cast<size_t>(r2) * srcW;
            const uint8_t* pRow3 = fusedStrip.data() + static_cast<size_t>(r3) * srcW;

            uint8_t* dstRow = outYStrip.data() + static_cast<size_t>(oy) * static_cast<size_t>(dstW);
            const float ty2 = ty * ty;
            const float ty3 = ty2 * ty;
            const float wy0 = 0.5f * (-ty + 2.0f * ty2 - ty3);
            const float wy1 = 0.5f * (2.0f - 5.0f * ty2 + 3.0f * ty3);
            const float wy2 = 0.5f * (ty + 4.0f * ty2 - 3.0f * ty3);
            const float wy3 = 0.5f * (-ty2 + ty3);

            for (int ox = 0; ox < dstW; ++ox) {
                const float fx = (static_cast<float>(ox) + 0.5f) * scaleX - 0.5f;
                const int ix = static_cast<int>(std::floor(fx));
                const float tx = fx - static_cast<float>(ix);

                const float h0 = cubicSampleRow(pRow0, srcW, ix, tx);
                const float h1 = cubicSampleRow(pRow1, srcW, ix, tx);
                const float h2 = cubicSampleRow(pRow2, srcW, ix, tx);
                const float h3 = cubicSampleRow(pRow3, srcW, ix, tx);
                float val = h0 * wy0 + h1 * wy1 + h2 * wy2 + h3 * wy3;

                if (clampedSharpen > 0.01f) {
                    const int cx = clampi(ix, 1, srcW - 2);
                    const float center = static_cast<float>(pRow1[cx]);
                    const float avgNbr = 0.25f * (pRow1[cx - 1] + pRow1[cx + 1] + pRow0[cx] + pRow2[cx]);
                    const float detail = center - avgNbr;
                    if (std::abs(detail) > 2.0f) {
                        val += detail * clampedSharpen;
                    }
                }
                dstRow[ox] = clampU8(static_cast<int>(val + 0.5f));
            }
        }

        env->SetByteArrayRegion(
            outNv21,
            static_cast<jsize>(dyStart) * static_cast<jsize>(dstW),
            static_cast<jsize>(outRows) * static_cast<jsize>(dstW),
            reinterpret_cast<const jbyte*>(outYStrip.data())
        );
    }

    const int srcHalfW = srcW / 2;
    const int srcHalfH = srcH / 2;
    const int dstHalfW = dstW / 2;
    const int dstHalfH = dstH / 2;
    const size_t srcYBytes = static_cast<size_t>(srcW) * static_cast<size_t>(srcH);
    const size_t dstYBytes = static_cast<size_t>(dstW) * static_cast<size_t>(dstH);

    constexpr int CHROMA_STRIP_H = 32;
    std::vector<uint8_t> srcUvStrip(static_cast<size_t>(CHROMA_STRIP_H + 2) * static_cast<size_t>(srcW));
    const int maxOutUvRows = (CHROMA_STRIP_H * dstHalfH + srcHalfH - 1) / srcHalfH + 4;
    std::vector<uint8_t> outUvStrip(static_cast<size_t>(maxOutUvRows) * static_cast<size_t>(dstW));

    for (int syStart = 0; syStart < srcHalfH; syStart += CHROMA_STRIP_H) {
        const int syEnd = std::min(syStart + CHROMA_STRIP_H, srcHalfH);
        const int loadStart = std::max(0, syStart - 1);
        const int loadEnd = std::min(srcHalfH, syEnd + 1);
        const int loadRows = loadEnd - loadStart;

        env->GetByteArrayRegion(
            frameRefs[0],
            static_cast<jsize>(srcYBytes + static_cast<size_t>(loadStart) * static_cast<size_t>(srcW)),
            static_cast<jsize>(static_cast<size_t>(loadRows) * static_cast<size_t>(srcW)),
            reinterpret_cast<jbyte*>(srcUvStrip.data())
        );

        const int dyStart = static_cast<int>(std::ceil(static_cast<float>(syStart) / scaleY));
        const int dyEnd = (syEnd == srcHalfH)
            ? dstHalfH
            : std::min(dstHalfH, static_cast<int>(std::ceil(static_cast<float>(syEnd) / scaleY)));
        const int outRows = std::max(0, dyEnd - dyStart);
        if (outRows == 0) continue;

        for (int oy = 0; oy < outRows; ++oy) {
            const float fy = (static_cast<float>(dyStart + oy) + 0.5f) * scaleY - 0.5f;
            const int iy = static_cast<int>(std::floor(fy));
            const float ty = fy - static_cast<float>(iy);
            const int r0 = clampi(iy - loadStart, 0, loadRows - 1);
            const int r1 = clampi(iy + 1 - loadStart, 0, loadRows - 1);
            const uint8_t* uv0 = srcUvStrip.data() + static_cast<size_t>(r0) * srcW;
            const uint8_t* uv1 = srcUvStrip.data() + static_cast<size_t>(r1) * srcW;
            uint8_t* dstRow = outUvStrip.data() + static_cast<size_t>(oy) * static_cast<size_t>(dstW);

            for (int ox = 0; ox < dstHalfW; ++ox) {
                const float fx = (static_cast<float>(ox) + 0.5f) * scaleX - 0.5f;
                const int ix = static_cast<int>(std::floor(fx));
                const float tx = fx - static_cast<float>(ix);
                const int x0 = clampi(ix, 0, srcHalfW - 1) * 2;
                const int x1 = clampi(ix + 1, 0, srcHalfW - 1) * 2;

                const float vTop = uv0[x0] + (uv0[x1] - uv0[x0]) * tx;
                const float vBot = uv1[x0] + (uv1[x1] - uv1[x0]) * tx;
                const float uTop = uv0[x0 + 1] + (uv0[x1 + 1] - uv0[x0 + 1]) * tx;
                const float uBot = uv1[x0 + 1] + (uv1[x1 + 1] - uv1[x0 + 1]) * tx;

                dstRow[ox * 2]     = clampU8(static_cast<int>(vTop + (vBot - vTop) * ty + 0.5f));
                dstRow[ox * 2 + 1] = clampU8(static_cast<int>(uTop + (uBot - uTop) * ty + 0.5f));
            }
        }

        env->SetByteArrayRegion(
            outNv21,
            static_cast<jsize>(dstYBytes + static_cast<size_t>(dyStart) * static_cast<size_t>(dstW)),
            static_cast<jsize>(outRows) * static_cast<jsize>(dstW),
            reinterpret_cast<const jbyte*>(outUvStrip.data())
        );
    }

    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeDrizzle108MpToFd(
    JNIEnv* env,
    jclass /* clazz */,
    jobjectArray framesArray,
    jintArray shiftsQuarterPx,
    jint frameCount,
    jint srcW,
    jint srcH,
    jint dstW,
    jint dstH,
    jfloat sharpenStrength,
    jfloat vibrantStrength,
    jint jpegQuality,
    jint fd
) {
    if (!framesArray || fd < 0 || frameCount < 1 || srcW < 64 || srcH < 64 || dstW < 64 || dstH < 64) {
        return JNI_FALSE;
    }

    const int safeFrames = std::min(static_cast<int>(frameCount), 4);
    if (env->GetArrayLength(framesArray) < safeFrames) return JNI_FALSE;

    const size_t srcYBytes = static_cast<size_t>(srcW) * static_cast<size_t>(srcH);
    const size_t srcNv21Size = srcYBytes + srcYBytes / 2;
    std::vector<jbyteArray> frameRefs(safeFrames, nullptr);
    for (int f = 0; f < safeFrames; ++f) {
        auto arr = static_cast<jbyteArray>(env->GetObjectArrayElement(framesArray, f));
        if (!arr || static_cast<size_t>(env->GetArrayLength(arr)) < srcNv21Size) {
            return JNI_FALSE;
        }
        frameRefs[f] = arr;
    }

    // Quarter-pixel shifts relative to frame 0 (default 0)
    std::vector<float> shiftX(safeFrames, 0.0f);
    std::vector<float> shiftY(safeFrames, 0.0f);
    if (shiftsQuarterPx && env->GetArrayLength(shiftsQuarterPx) >= safeFrames * 2) {
        std::vector<jint> raw(static_cast<size_t>(safeFrames) * 2);
        env->GetIntArrayRegion(shiftsQuarterPx, 0, safeFrames * 2, raw.data());
        for (int f = 0; f < safeFrames; ++f) {
            shiftX[f] = static_cast<float>(clampi(raw[f * 2], -192, 192)) * 0.25f;
            shiftY[f] = static_cast<float>(clampi(raw[f * 2 + 1], -192, 192)) * 0.25f;
        }
    }

    StreamingJpegWriter writer(fd, jpegQuality);
    if (!writer.writeHeaders(dstW, dstH)) {
        return JNI_FALSE;
    }

    const float scaleX = static_cast<float>(srcW) / static_cast<float>(dstW);
    const float scaleY = static_cast<float>(srcH) / static_cast<float>(dstH);
    const float sharpen = std::max(0.0f, std::min(1.0f, static_cast<float>(sharpenStrength)));
    const float vibrant = std::max(0.0f, std::min(1.0f, static_cast<float>(vibrantStrength)));

    // Build subtle Leica Vibrant S-curve LUT for luma
    uint8_t lumaLut[256];
    for (int i = 0; i < 256; ++i) {
        const float x = static_cast<float>(i) / 255.0f;
        // Gentle shadow lift + clean S-curve contrast without clipping highlights
        const float lift = x + vibrant * 0.035f * std::sin(3.1415926f * x) * (1.0f - x);
        const float sCurve = lift + vibrant * 0.03f * std::sin(6.2831852f * lift - 3.1415926f);
        lumaLut[i] = clampU8(static_cast<int>(sCurve * 255.0f + 0.5f));
    }
    const float satGain = 1.0f + vibrant * 0.14f;

    // 16-row MCU strip buffers (< 8 MB native RAM total!)
    constexpr int MCU_H = 16;
    constexpr int SRC_PAD = 4;
    const int srcHalfW = srcW / 2;
    const int srcHalfH = srcH / 2;
    const int dstHalfW = dstW / 2;

    std::vector<uint8_t> yStrip(static_cast<size_t>(MCU_H) * static_cast<size_t>(dstW));
    std::vector<uint8_t> cbStrip(8u * static_cast<size_t>(dstHalfW));
    std::vector<uint8_t> crStrip(8u * static_cast<size_t>(dstHalfW));

    const int maxSrcLumaRows = static_cast<int>(std::ceil(static_cast<float>(MCU_H) * scaleY)) + 2 * SRC_PAD + 8;
    std::vector<std::vector<uint8_t>> srcLumaStrips(
        safeFrames,
        std::vector<uint8_t>(static_cast<size_t>(maxSrcLumaRows) * static_cast<size_t>(srcW))
    );

    const int maxSrcUvRows = static_cast<int>(std::ceil(8.0f * scaleY)) + 6;
    std::vector<std::vector<uint8_t>> srcUvStrips(
        safeFrames,
        std::vector<uint8_t>(static_cast<size_t>(maxSrcUvRows) * static_cast<size_t>(srcW))
    );

    for (int dstYStart = 0; dstYStart < dstH; dstYStart += MCU_H) {
        const int stripRows = std::min(MCU_H, dstH - dstYStart);

        // Compute inclusive source Y window needed for all frames (accounting for shifts)
        const int minSyFloat = static_cast<int>(std::floor((static_cast<float>(dstYStart) + 0.5f) * scaleY - 0.5f));
        const int maxSyFloat = static_cast<int>(std::ceil((static_cast<float>(dstYStart + stripRows - 1) + 0.5f) * scaleY - 0.5f));
        const int refLoadStart = clampi(minSyFloat - SRC_PAD, 0, srcH - 1);
        const int refLoadEnd = clampi(maxSyFloat + SRC_PAD + 1, refLoadStart + 1, srcH);
        const int refLoadRows = refLoadEnd - refLoadStart;

        for (int f = 0; f < safeFrames; ++f) {
            const int dyInt = static_cast<int>(std::llround(shiftY[f]));
            for (int r = 0; r < refLoadRows; ++r) {
                const int srcRow = clampi(refLoadStart + r + dyInt, 0, srcH - 1);
                env->GetByteArrayRegion(
                    frameRefs[f],
                    static_cast<jsize>(srcRow) * static_cast<jsize>(srcW),
                    static_cast<jsize>(srcW),
                    reinterpret_cast<jbyte*>(srcLumaStrips[f].data() + static_cast<size_t>(r) * srcW)
                );
            }
        }

        // Sub-pixel Drizzle fusion + Catmull-Rom directional reconstruction + micro-contrast
        for (int oy = 0; oy < stripRows; ++oy) {
            const int absY = dstYStart + oy;
            const float fy = (static_cast<float>(absY) + 0.5f) * scaleY - 0.5f;
            const int iyRef = static_cast<int>(std::floor(fy));
            const float tyRef = fy - static_cast<float>(iyRef);

            const int r0 = clampi(iyRef - 1 - refLoadStart, 0, refLoadRows - 1);
            const int r1 = clampi(iyRef     - refLoadStart, 0, refLoadRows - 1);
            const int r2 = clampi(iyRef + 1 - refLoadStart, 0, refLoadRows - 1);
            const int r3 = clampi(iyRef + 2 - refLoadStart, 0, refLoadRows - 1);

            const uint8_t* refRow0 = srcLumaStrips[0].data() + static_cast<size_t>(r0) * srcW;
            const uint8_t* refRow1 = srcLumaStrips[0].data() + static_cast<size_t>(r1) * srcW;
            const uint8_t* refRow2 = srcLumaStrips[0].data() + static_cast<size_t>(r2) * srcW;
            const uint8_t* refRow3 = srcLumaStrips[0].data() + static_cast<size_t>(r3) * srcW;

            const float ty2 = tyRef * tyRef;
            const float ty3 = ty2 * tyRef;
            const float wy0 = 0.5f * (-tyRef + 2.0f * ty2 - ty3);
            const float wy1 = 0.5f * (2.0f - 5.0f * ty2 + 3.0f * ty3);
            const float wy2 = 0.5f * (tyRef + 4.0f * ty2 - 3.0f * ty3);
            const float wy3 = 0.5f * (-ty2 + ty3);

            uint8_t* dstRow = yStrip.data() + static_cast<size_t>(oy) * static_cast<size_t>(dstW);

            for (int ox = 0; ox < dstW; ++ox) {
                const float fx = (static_cast<float>(ox) + 0.5f) * scaleX - 0.5f;
                const int ix = static_cast<int>(std::floor(fx));
                const float tx = fx - static_cast<float>(ix);

                const float h0 = cubicSampleRow(refRow0, srcW, ix, tx);
                const float h1 = cubicSampleRow(refRow1, srcW, ix, tx);
                const float h2 = cubicSampleRow(refRow2, srcW, ix, tx);
                const float h3 = cubicSampleRow(refRow3, srcW, ix, tx);
                float baseVal = h0 * wy0 + h1 * wy1 + h2 * wy2 + h3 * wy3;

                // Drizzle quarter-pixel accumulation across burst frames with ghost rejection
                float acc = baseVal * 2.2f;
                float wSum = 2.2f;
                for (int f = 1; f < safeFrames; ++f) {
                    const float dyFrac = shiftY[f] - static_cast<float>(std::llround(shiftY[f]));
                    const float fxMov = fx + shiftX[f];
                    const float fyMov = fy + dyFrac;
                    const int mix = clampi(static_cast<int>(std::floor(fxMov)), 0, srcW - 2);
                    const int miy = clampi(static_cast<int>(std::floor(fyMov)) - refLoadStart, 0, refLoadRows - 2);
                    const float mtx = fxMov - std::floor(fxMov);
                    const float mty = fyMov - std::floor(fyMov);

                    const uint8_t* mr0 = srcLumaStrips[f].data() + static_cast<size_t>(miy) * srcW;
                    const uint8_t* mr1 = srcLumaStrips[f].data() + static_cast<size_t>(miy + 1) * srcW;
                    const float top = static_cast<float>(mr0[mix]) + (static_cast<float>(mr0[mix + 1]) - mr0[mix]) * std::max(0.0f, std::min(1.0f, mtx));
                    const float bot = static_cast<float>(mr1[mix]) + (static_cast<float>(mr1[mix + 1]) - mr1[mix]) * std::max(0.0f, std::min(1.0f, mtx));
                    const float mSample = top + (bot - top) * std::max(0.0f, std::min(1.0f, mty));

                    const float diff = std::abs(mSample - baseVal);
                    if (diff < 20.0f) {
                        // Higher weight when sub-pixel sample lands near integer source center
                        const float subDist = std::abs(fxMov - std::round(fxMov)) + std::abs(fyMov - std::round(fyMov));
                        const float w = (1.35f - subDist * 0.45f) * (diff < 7.0f ? 1.0f : 0.45f);
                        acc += mSample * w;
                        wSum += w;
                    }
                }
                float fused = acc / wSum;

                // Edge-aware detail enhancement on reference luminance
                if (sharpen > 0.01f) {
                    const int cx = clampi(ix, 1, srcW - 2);
                    const float center = static_cast<float>(refRow1[cx]);
                    const float avgNbr = 0.25f * (refRow1[cx - 1] + refRow1[cx + 1] + refRow0[cx] + refRow2[cx]);
                    const float detail = center - avgNbr;
                    if (std::abs(detail) > 2.0f) {
                        fused += detail * sharpen;
                    }
                }

                const int qY = clampi(static_cast<int>(fused + 0.5f), 0, 255);
                dstRow[ox] = lumaLut[qY];
            }
        }

        // Load corresponding NV21 chroma strips (half resolution, V then U)
        const int halfStripRows = (stripRows + 1) / 2;
        const int dstHalfYStart = dstYStart / 2;
        const int minUvSy = static_cast<int>(std::floor((static_cast<float>(dstHalfYStart) + 0.5f) * scaleY - 0.5f));
        const int maxUvSy = static_cast<int>(std::ceil((static_cast<float>(dstHalfYStart + halfStripRows - 1) + 0.5f) * scaleY - 0.5f));
        const int uvLoadStart = clampi(minUvSy - 1, 0, srcHalfH - 1);
        const int uvLoadEnd = clampi(maxUvSy + 2, uvLoadStart + 1, srcHalfH);
        const int uvLoadRows = uvLoadEnd - uvLoadStart;

        for (int f = 0; f < safeFrames; ++f) {
            const int dyUv = static_cast<int>(std::llround(shiftY[f] * 0.5f));
            for (int r = 0; r < uvLoadRows; ++r) {
                const int srcRow = clampi(uvLoadStart + r + dyUv, 0, srcHalfH - 1);
                env->GetByteArrayRegion(
                    frameRefs[f],
                    static_cast<jsize>(srcYBytes + static_cast<size_t>(srcRow) * static_cast<size_t>(srcW)),
                    static_cast<jsize>(srcW),
                    reinterpret_cast<jbyte*>(srcUvStrips[f].data() + static_cast<size_t>(r) * srcW)
                );
            }
        }

        for (int oy = 0; oy < halfStripRows; ++oy) {
            const float fy = (static_cast<float>(dstHalfYStart + oy) + 0.5f) * scaleY - 0.5f;
            const int iy = static_cast<int>(std::floor(fy));
            const float ty = fy - static_cast<float>(iy);
            const int r0 = clampi(iy - uvLoadStart, 0, uvLoadRows - 1);
            const int r1 = clampi(iy + 1 - uvLoadStart, 0, uvLoadRows - 1);

            uint8_t* dstCbRow = cbStrip.data() + static_cast<size_t>(oy) * static_cast<size_t>(dstHalfW);
            uint8_t* dstCrRow = crStrip.data() + static_cast<size_t>(oy) * static_cast<size_t>(dstHalfW);

            const uint8_t* uv0 = srcUvStrips[0].data() + static_cast<size_t>(r0) * srcW;
            const uint8_t* uv1 = srcUvStrips[0].data() + static_cast<size_t>(r1) * srcW;

            for (int ox = 0; ox < dstHalfW; ++ox) {
                const float fx = (static_cast<float>(ox) + 0.5f) * scaleX - 0.5f;
                const int ix = static_cast<int>(std::floor(fx));
                const float tx = fx - static_cast<float>(ix);
                const int x0 = clampi(ix, 0, srcHalfW - 1) * 2;
                const int x1 = clampi(ix + 1, 0, srcHalfW - 1) * 2;

                const float v0 = (uv0[x0] + (uv0[x1] - uv0[x0]) * tx) + ((uv1[x0] + (uv1[x1] - uv1[x0]) * tx) - (uv0[x0] + (uv0[x1] - uv0[x0]) * tx)) * ty;
                const float u0 = (uv0[x0 + 1] + (uv0[x1 + 1] - uv0[x0 + 1]) * tx) + ((uv1[x0 + 1] + (uv1[x1 + 1] - uv1[x0 + 1]) * tx) - (uv0[x0 + 1] + (uv0[x1 + 1] - uv0[x0 + 1]) * tx)) * ty;

                float accV = v0 * 2.0f;
                float accU = u0 * 2.0f;
                float cwSum = 2.0f;
                for (int f = 1; f < safeFrames; ++f) {
                    const int dxUv = static_cast<int>(std::llround(shiftX[f] * 0.5f));
                    const int sx = clampi(ix + dxUv, 0, srcHalfW - 1) * 2;
                    const float vf = static_cast<float>(srcUvStrips[f][static_cast<size_t>(r0) * srcW + sx]);
                    const float uf = static_cast<float>(srcUvStrips[f][static_cast<size_t>(r0) * srcW + sx + 1]);
                    if (std::abs(vf - v0) < 12.0f && std::abs(uf - u0) < 12.0f) {
                        accV += vf;
                        accU += uf;
                        cwSum += 1.0f;
                    }
                }
                const float finalCr = 128.0f + ((accV / cwSum) - 128.0f) * satGain;
                const float finalCb = 128.0f + ((accU / cwSum) - 128.0f) * satGain;
                dstCrRow[ox] = clampU8(static_cast<int>(finalCr + 0.5f));
                dstCbRow[ox] = clampU8(static_cast<int>(finalCb + 0.5f));
            }
        }

        writer.encodeMcuStrip(yStrip.data(), cbStrip.data(), crStrip.data(), dstW, stripRows);
    }

    return writer.finish() ? JNI_TRUE : JNI_FALSE;
}
