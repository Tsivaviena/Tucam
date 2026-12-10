package com.example.camera.data

import java.io.BufferedOutputStream
import java.io.OutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin ITU-T T.81 Baseline 4:2:0 JFIF Streaming JPEG Encoder.
 * Uses <4 MB RAM even for 12032x9024 (108 MP) by streaming 16-row MCU strips directly
 * to an OutputStream — acting as both an OOM-free 108MP fallback when native libs are absent
 * and a verifiable reference implementation for the C++ encoder in libtucana_remosaic.so.
 */
object StreamingJpegEncoder {

  private val ZIG_ZAG = intArrayOf(
    0, 1, 5, 6, 14, 15, 27, 28,
    2, 4, 7, 13, 16, 26, 29, 42,
    3, 8, 12, 17, 25, 30, 41, 43,
    9, 11, 18, 24, 31, 40, 44, 53,
    10, 19, 23, 32, 39, 45, 52, 54,
    20, 22, 33, 38, 46, 51, 55, 60,
    21, 34, 37, 47, 50, 56, 59, 61,
    35, 36, 48, 49, 57, 58, 62, 63,
  )

  private val STD_LUM_QUANT = intArrayOf(
    16, 11, 10, 16, 24, 40, 51, 61,
    12, 12, 14, 19, 26, 58, 60, 55,
    14, 13, 16, 24, 40, 57, 69, 56,
    14, 17, 22, 29, 51, 87, 80, 62,
    18, 22, 37, 56, 68, 109, 103, 77,
    24, 35, 55, 64, 81, 104, 113, 92,
    49, 64, 78, 87, 103, 121, 120, 101,
    72, 92, 95, 98, 112, 100, 103, 99,
  )

  private val STD_CHROM_QUANT = intArrayOf(
    17, 18, 24, 47, 99, 99, 99, 99,
    18, 21, 26, 66, 99, 99, 99, 99,
    24, 26, 56, 99, 99, 99, 99, 99,
    47, 66, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
    99, 99, 99, 99, 99, 99, 99, 99,
  )

  private val DC_LUM_BITS = intArrayOf(0, 0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0)
  private val DC_LUM_VALS = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)

  private val DC_CHROM_BITS = intArrayOf(0, 0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0)
  private val DC_CHROM_VALS = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)

  private val AC_LUM_BITS = intArrayOf(0, 0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d)
  private val AC_LUM_VALS = intArrayOf(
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
    0xf9, 0xfa,
  )

  private val AC_CHROM_BITS = intArrayOf(0, 0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77)
  private val AC_CHROM_VALS = intArrayOf(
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
    0xf9, 0xfa,
  )

  private val DCT_BASIS = Array(8) { u ->
    val alpha = if (u == 0) 1.0 / sqrt(2.0) else 1.0
    FloatArray(8) { x ->
      (0.5 * alpha * cos(((2.0 * x + 1.0) * u * PI) / 16.0)).toFloat()
    }
  }

  private fun buildHuffTable(bits: IntArray, vals: IntArray): Pair<IntArray, IntArray> {
    val codes = IntArray(256)
    val lens = IntArray(256)
    var code = 0
    var idx = 0
    for (len in 1..16) {
      val cnt = bits[len]
      for (i in 0 until cnt) {
        val sym = vals[idx++]
        codes[sym] = code
        lens[sym] = len
        code++
      }
      code = code shl 1
    }
    return codes to lens
  }

  /**
   * Upscale & stream-encode an NV21 frame directly to [dstW] x [dstH] JPEG in 16-row MCU strips.
   * Peak allocation: ~1.5 MB regardless of output resolution.
   */
  fun encodeNv21UpscaledToStream(
    srcNv21: ByteArray,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    quality: Int = 94,
    sharpenStrength: Float = 0.35f,
    output: OutputStream,
  ): Boolean {
    if (srcW < 16 || srcH < 16 || dstW < 16 || dstH < 16) return false
    val expectedSrc = srcW * srcH + (srcW * srcH) / 2
    if (srcNv21.size < expectedSrc) return false

    val bos = BufferedOutputStream(output, 65536)
    val q = quality.coerceIn(1, 100)
    val scale = if (q < 50) 5000 / q else 200 - 2 * q

    val qtLum = IntArray(64)
    val qtChrom = IntArray(64)
    val invQtLum = FloatArray(64)
    val invQtChrom = FloatArray(64)
    for (i in 0 until 64) {
      val minQ = if (i == 0) 2 else 1
      val l = ((STD_LUM_QUANT[i] * scale + 50) / 100).coerceIn(minQ, 255)
      val c = ((STD_CHROM_QUANT[i] * scale + 50) / 100).coerceIn(minQ, 255)
      qtLum[i] = l
      qtChrom[i] = c
      invQtLum[i] = 1.0f / l.toFloat()
      invQtChrom[i] = 1.0f / c.toFloat()
    }

    val (dcLumCodes, dcLumLens) = buildHuffTable(DC_LUM_BITS, DC_LUM_VALS)
    val (dcChromCodes, dcChromLens) = buildHuffTable(DC_CHROM_BITS, DC_CHROM_VALS)
    val (acLumCodes, acLumLens) = buildHuffTable(AC_LUM_BITS, AC_LUM_VALS)
    val (acChromCodes, acChromLens) = buildHuffTable(AC_CHROM_BITS, AC_CHROM_VALS)

    // SOI + APP0
    bos.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
    bos.write(
      byteArrayOf(
        0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10,
        'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0x00,
        0x01, 0x01, 0x00,
        0x00, 0x01, 0x00, 0x01,
        0x00, 0x00,
      )
    )

    fun writeDqt(id: Int, naturalTable: IntArray) {
      bos.write(0xFF)
      bos.write(0xDB)
      bos.write(0x00)
      bos.write(0x43)
      bos.write(id)
      val zz = ByteArray(64)
      for (nat in 0 until 64) {
        zz[ZIG_ZAG[nat]] = naturalTable[nat].toByte()
      }
      bos.write(zz)
    }

    writeDqt(0, qtLum)
    writeDqt(1, qtChrom)

    // SOF0
    bos.write(
      byteArrayOf(
        0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08,
        ((dstH ushr 8) and 0xFF).toByte(), (dstH and 0xFF).toByte(),
        ((dstW ushr 8) and 0xFF).toByte(), (dstW and 0xFF).toByte(),
        0x03,
        0x01, 0x22, 0x00,
        0x02, 0x11, 0x01,
        0x03, 0x11, 0x01,
      )
    )

    fun writeDht(tcTh: Int, bits: IntArray, vals: IntArray) {
      val len = 2 + 1 + 16 + vals.size
      bos.write(0xFF)
      bos.write(0xC4)
      bos.write((len ushr 8) and 0xFF)
      bos.write(len and 0xFF)
      bos.write(tcTh)
      for (i in 1..16) bos.write(bits[i])
      for (v in vals) bos.write(v)
    }

    writeDht(0x00, DC_LUM_BITS, DC_LUM_VALS)
    writeDht(0x10, AC_LUM_BITS, AC_LUM_VALS)
    writeDht(0x01, DC_CHROM_BITS, DC_CHROM_VALS)
    writeDht(0x11, AC_CHROM_BITS, AC_CHROM_VALS)

    // SOS
    bos.write(
      byteArrayOf(
        0xFF.toByte(), 0xDA.toByte(), 0x00, 0x0C, 0x03,
        0x01, 0x00,
        0x02, 0x11,
        0x03, 0x11,
        0x00, 0x3F, 0x00,
      )
    )

    var bitBuf = 0
    var bitCnt = 0
    val dcPred = IntArray(3)

    fun putBits(code: Int, len: Int) {
      bitBuf = (bitBuf shl len) or (code and ((1 shl len) - 1))
      bitCnt += len
      while (bitCnt >= 8) {
        bitCnt -= 8
        val b = (bitBuf ushr bitCnt) and 0xFF
        bos.write(b)
        if (b == 0xFF) bos.write(0x00)
      }
    }

    fun bitSize(v: Int): Int {
      var av = if (v < 0) -v else v
      var s = 0
      while (av > 0) {
        av = av ushr 1
        s++
      }
      return s
    }

    val block = FloatArray(64)
    val tmp = FloatArray(64)
    val zzCoeff = IntArray(64)

    fun encodeBlock(
      invQt: FloatArray,
      dcCodes: IntArray,
      dcLens: IntArray,
      acCodes: IntArray,
      acLens: IntArray,
      compIdx: Int,
    ) {
      for (y in 0 until 8) {
        val rowOff = y * 8
        for (u in 0 until 8) {
          val m = DCT_BASIS[u]
          tmp[rowOff + u] =
            block[rowOff] * m[0] + block[rowOff + 1] * m[1] + block[rowOff + 2] * m[2] + block[rowOff + 3] * m[3] +
              block[rowOff + 4] * m[4] + block[rowOff + 5] * m[5] + block[rowOff + 6] * m[6] + block[rowOff + 7] * m[7]
        }
      }
      for (v in 0 until 8) {
        val mv = DCT_BASIS[v]
        for (u in 0 until 8) {
          val valF =
            tmp[u] * mv[0] + tmp[8 + u] * mv[1] + tmp[16 + u] * mv[2] + tmp[24 + u] * mv[3] +
              tmp[32 + u] * mv[4] + tmp[40 + u] * mv[5] + tmp[48 + u] * mv[6] + tmp[56 + u] * mv[7]
          val nat = v * 8 + u
          val qf = valF * invQt[nat]
          val qi = (if (qf >= 0f) (qf + 0.5f) else (qf - 0.5f)).toInt().coerceIn(-1023, 1023)
          zzCoeff[ZIG_ZAG[nat]] = qi
        }
      }

      val dc = zzCoeff[0]
      val diff = (dc - dcPred[compIdx]).coerceIn(-2047, 2047)
      dcPred[compIdx] += diff
      if (diff == 0) {
        putBits(dcCodes[0], dcLens[0])
      } else {
        val s = bitSize(diff)
        val mag = if (diff < 0) diff - 1 else diff
        putBits(dcCodes[s], dcLens[s])
        putBits(mag, s)
      }

      var lastNz = 0
      for (k in 63 downTo 1) {
        if (zzCoeff[k] != 0) {
          lastNz = k
          break
        }
      }
      if (lastNz == 0) {
        putBits(acCodes[0x00], acLens[0x00])
        return
      }
      var zeroRun = 0
      for (k in 1..lastNz) {
        val c = zzCoeff[k]
        if (c == 0) {
          zeroRun++
        } else {
          while (zeroRun >= 16) {
            putBits(acCodes[0xF0], acLens[0xF0])
            zeroRun -= 16
          }
          val s = bitSize(c)
          val sym = (zeroRun shl 4) or s
          val mag = if (c < 0) c - 1 else c
          putBits(acCodes[sym], acLens[sym])
          putBits(mag, s)
          zeroRun = 0
        }
      }
      if (lastNz < 63) {
        putBits(acCodes[0x00], acLens[0x00])
      }
    }

    val scaleX = srcW.toFloat() / dstW.toFloat()
    val scaleY = srcH.toFloat() / dstH.toFloat()
    val dstHalfW = dstW / 2
    val srcHalfW = srcW / 2
    val srcHalfH = srcH / 2
    val srcYOffset = srcW * srcH

    val yStrip = ByteArray(16 * dstW)
    val cbStrip = ByteArray(8 * dstHalfW)
    val crStrip = ByteArray(8 * dstHalfW)
    val sharp = sharpenStrength.coerceIn(0f, 0.8f)

    var dstYStart = 0
    while (dstYStart < dstH) {
      val stripRows = min(16, dstH - dstYStart)
      for (oy in 0 until stripRows) {
        val fy = (dstYStart + oy + 0.5f) * scaleY - 0.5f
        val iy = floor(fy).toInt()
        val ty = fy - iy.toFloat()
        val y0 = iy.coerceIn(0, srcH - 1)
        val y1 = (iy + 1).coerceIn(0, srcH - 1)
        val r0Off = y0 * srcW
        val r1Off = y1 * srcW
        val ym = (iy - 1).coerceIn(0, srcH - 1) * srcW
        val dstOff = oy * dstW

        for (ox in 0 until dstW) {
          val fx = (ox + 0.5f) * scaleX - 0.5f
          val ix = floor(fx).toInt()
          val tx = fx - ix.toFloat()
          val x0 = ix.coerceIn(0, srcW - 1)
          val x1 = (ix + 1).coerceIn(0, srcW - 1)
          val xm = (ix - 1).coerceIn(0, srcW - 1)

          val p00 = srcNv21[r0Off + x0].toInt() and 0xFF
          val p10 = srcNv21[r0Off + x1].toInt() and 0xFF
          val p01 = srcNv21[r1Off + x0].toInt() and 0xFF
          val p11 = srcNv21[r1Off + x1].toInt() and 0xFF
          val top = p00 + (p10 - p00) * tx
          val bot = p01 + (p11 - p01) * tx
          var valF = top + (bot - top) * ty

          if (sharp > 0.01f) {
            val avg = 0.25f * (
              (srcNv21[r0Off + xm].toInt() and 0xFF) +
                p10 +
                (srcNv21[ym + x0].toInt() and 0xFF) +
                p01
              )
            val detail = p00 - avg
            if (abs(detail) > 2f) {
              valF += detail * sharp
            }
          }
          yStrip[dstOff + ox] = valF.roundToInt().coerceIn(0, 255).toByte()
        }
      }

      val halfRows = (stripRows + 1) / 2
      val dstHalfYStart = dstYStart / 2
      for (oy in 0 until halfRows) {
        val fy = (dstHalfYStart + oy + 0.5f) * scaleY - 0.5f
        val iy = floor(fy).toInt()
        val ty = fy - iy.toFloat()
        val y0 = iy.coerceIn(0, srcHalfH - 1)
        val y1 = (iy + 1).coerceIn(0, srcHalfH - 1)
        val r0Off = srcYOffset + y0 * srcW
        val r1Off = srcYOffset + y1 * srcW
        val dstOff = oy * dstHalfW

        for (ox in 0 until dstHalfW) {
          val fx = (ox + 0.5f) * scaleX - 0.5f
          val ix = floor(fx).toInt()
          val tx = fx - ix.toFloat()
          val x0 = ix.coerceIn(0, srcHalfW - 1) * 2
          val x1 = (ix + 1).coerceIn(0, srcHalfW - 1) * 2

          val v00 = srcNv21[r0Off + x0].toInt() and 0xFF
          val v10 = srcNv21[r0Off + x1].toInt() and 0xFF
          val v01 = srcNv21[r1Off + x0].toInt() and 0xFF
          val v11 = srcNv21[r1Off + x1].toInt() and 0xFF
          val vVal = (v00 + (v10 - v00) * tx) + ((v01 + (v11 - v01) * tx) - (v00 + (v10 - v00) * tx)) * ty

          val u00 = srcNv21[r0Off + x0 + 1].toInt() and 0xFF
          val u10 = srcNv21[r0Off + x1 + 1].toInt() and 0xFF
          val u01 = srcNv21[r1Off + x0 + 1].toInt() and 0xFF
          val u11 = srcNv21[r1Off + x1 + 1].toInt() and 0xFF
          val uVal = (u00 + (u10 - u00) * tx) + ((u01 + (u11 - u01) * tx) - (u00 + (u10 - u00) * tx)) * ty

          crStrip[dstOff + ox] = vVal.roundToInt().coerceIn(0, 255).toByte()
          cbStrip[dstOff + ox] = uVal.roundToInt().coerceIn(0, 255).toByte()
        }
      }

      var mx = 0
      while (mx < dstW) {
        for (by in 0 until 2) {
          for (bx in 0 until 2) {
            val x0 = mx + bx * 8
            val y0 = by * 8
            for (r in 0 until 8) {
              val sy = min(y0 + r, stripRows - 1)
              val rowOff = sy * dstW
              for (c in 0 until 8) {
                val sx = min(x0 + c, dstW - 1)
                block[r * 8 + c] = (yStrip[rowOff + sx].toInt() and 0xFF) - 128f
              }
            }
            encodeBlock(invQtLum, dcLumCodes, dcLumLens, acLumCodes, acLumLens, 0)
          }
        }
        val cx0 = mx / 2
        for (r in 0 until 8) {
          val sy = min(r, halfRows - 1)
          val rowOff = sy * dstHalfW
          for (c in 0 until 8) {
            val sx = min(cx0 + c, dstHalfW - 1)
            block[r * 8 + c] = (cbStrip[rowOff + sx].toInt() and 0xFF) - 128f
          }
        }
        encodeBlock(invQtChrom, dcChromCodes, dcChromLens, acChromCodes, acChromLens, 1)

        for (r in 0 until 8) {
          val sy = min(r, halfRows - 1)
          val rowOff = sy * dstHalfW
          for (c in 0 until 8) {
            val sx = min(cx0 + c, dstHalfW - 1)
            block[r * 8 + c] = (crStrip[rowOff + sx].toInt() and 0xFF) - 128f
          }
        }
        encodeBlock(invQtChrom, dcChromCodes, dcChromLens, acChromCodes, acChromLens, 2)

        mx += 16
      }

      dstYStart += 16
    }

    if (bitCnt > 0) {
      val pad = 8 - bitCnt
      putBits((1 shl pad) - 1, pad)
    }
    bos.write(0xFF)
    bos.write(0xD9)
    bos.flush()
    return true
  }
}
