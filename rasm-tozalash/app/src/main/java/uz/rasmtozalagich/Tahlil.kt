package uz.rasmtozalagich

import android.content.ContentResolver
import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Bitta rasm va uning tahlil natijalari. */
class Rasm(
    val id: Long,
    val uri: Uri,
    val nomi: String,
    val hajm: Long,
    var eni: Int,
    var boyi: Int,
    val vaqt: Long,          // millisoniya
    val papka: String,       // papka (albom) nomi
    val papkaId: Long = 0L,
) {
    var hash: Long = 0L
    var kichik: ByteArray? = null   // 64x64 kulrang nusxa — aniq solishtirish uchun
    var rang = IntArray(3)
    var nisbat = 1f          // eni / bo'yi
    var otkirlik = 0.0       // Laplasian dispersiyasi
    var yoruglik = 0.0       // 0..1 (1 = yaxshi ekspozitsiya)
    var yuzlarSoni = -1      // -1 = tekshirilmagan
    var kozOchiq = -1f       // 0..1, -1 = noma'lum
    var tabassum = -1f
    var ball = 0.0           // 0..100
    var tahlilQilindi = false

    // foydalanuvchi tanlovi
    var qoladi = true
}

/** Galereyadagi papka (albom). */
class Papka(val id: Long, val nomi: String) {
    val rasmlar = ArrayList<Rasm>()
    var tanlangan = false
    val hajm: Long get() = rasmlar.sumOf { it.hajm }
    val muqova: Rasm get() = rasmlar.maxBy { it.vaqt }
}

class Guruh(val rasmlar: MutableList<Rasm>) {
    val papka: String get() = rasmlar.first().papka
    val engYaxshi: Rasm get() = rasmlar.maxBy { it.ball }
    val ochiriladi: List<Rasm> get() = rasmlar.filter { !it.qoladi }
}

/**
 * O'xshashlik darajalari.
 * vaqtliChegara/umumiyChegara — dHash farqi (10 daqiqa ichida / istalgan vaqtda olinganlar uchun),
 * rangChegara — rang farqi, blokChegara — rasmning eng ko'p farq qilgan bo'lagi
 * (masalan, bir xil afishada boshqa odam yuzi bo'lsa, shu bo'lak katta farq beradi).
 */
enum class Daraja(val vaqtliChegara: Int, val umumiyChegara: Int, val rangChegara: Int, val blokChegara: Float) {
    QATIY(14, 6, 15, 0.65f),
    ORTA(20, 8, 20, 0.80f),
    KENG(26, 10, 28, 0.95f),
}

class Tahlilchi(private val cr: ContentResolver) {

    // ------------------------------------------------------------ ro'yxat
    /** Telefondagi barcha papkalar, rasmlari bilan (ko'p rasmlisi birinchi). */
    fun papkalar(): List<Papka> {
        val map = LinkedHashMap<Long, Papka>()
        for (r in rasmlarniOl()) map.getOrPut(r.papkaId) { Papka(r.papkaId, r.papka) }.rasmlar.add(r)
        return map.values.sortedWith(compareByDescending<Papka> { kameraMi(it.nomi) }.thenByDescending { it.rasmlar.size })
    }

    private fun kameraMi(n: String) = n.equals("Camera", true) || n.equals("DCIM", true) || n.equals("Kamera", true)

    fun rasmlarniOl(): List<Rasm> {
        val natija = ArrayList<Rasm>()
        val kolleksiya = if (Build.VERSION.SDK_INT >= 29)
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        val ustunlar = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
        )
        cr.query(kolleksiya, ustunlar, null, null, "${MediaStore.Images.Media.DATE_ADDED} ASC")?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val iNom = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val iHajm = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val iEn = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val iBo = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
            val iVaqt = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val iQoshildi = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val iTur = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            val iPapkaId = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
            val iPapka = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            while (c.moveToNext()) {
                val tur = c.getString(iTur) ?: ""
                if (tur == "image/gif") continue
                val papka = c.getString(iPapka) ?: "Boshqa"
                val nom = c.getString(iNom) ?: ""
                val id = c.getLong(iId)
                var vaqt = c.getLong(iVaqt)
                if (vaqt <= 0) vaqt = c.getLong(iQoshildi) * 1000
                natija += Rasm(
                    id = id,
                    uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                    nomi = nom,
                    hajm = c.getLong(iHajm),
                    eni = c.getInt(iEn),
                    boyi = c.getInt(iBo),
                    vaqt = vaqt,
                    papka = papka,
                    papkaId = c.getLong(iPapkaId),
                )
            }
        }
        natija.sortBy { it.vaqt }
        return natija
    }

    // ------------------------------------------------------- kichik rasm
    fun kichikRasm(uri: Uri, olcham: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            cr.loadThumbnail(uri, Size(olcham, olcham), null)
        } else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1
            while (o.outWidth / (s * 2) >= olcham && o.outHeight / (s * 2) >= olcham) s *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = s }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
        }
    } catch (e: Throwable) {
        null
    }

    // ------------------------------------------------- bitta rasm tahlili
    fun tahlil(r: Rasm) {
        val b = kichikRasm(r.uri, 512) ?: return
        try {
            r.nisbat = b.width.toFloat() / max(1, b.height)
            if (r.eni <= 0 || r.boyi <= 0) {
                r.eni = b.width; r.boyi = b.height
            }
            // 1) dHash (9x8) + o'rtacha rang
            val k = Bitmap.createScaledBitmap(b, 9, 8, true)
            val px = IntArray(72)
            k.getPixels(px, 0, 9, 0, 0, 9, 8)
            var h = 0L
            var bit = 0
            var sr = 0; var sg = 0; var sb = 0
            for (y in 0 until 8) for (x in 0 until 8) {
                val a = yorug(px[y * 9 + x]); val c = yorug(px[y * 9 + x + 1])
                if (a > c) h = h or (1L shl bit)
                bit++
            }
            for (p in px) { sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255 }
            r.hash = h
            val k64 = Bitmap.createScaledBitmap(b, 64, 64, true)
            val p64 = IntArray(64 * 64)
            k64.getPixels(p64, 0, 64, 0, 0, 64, 64)
            r.kichik = ByteArray(64 * 64) { yorug(p64[it]).toInt().coerceIn(0, 255).toByte() }
            if (k64 != b) k64.recycle()
            r.rang = intArrayOf(sr / 72, sg / 72, sb / 72)
            if (k != b) k.recycle()

            // 2) o'tkirlik va yorug'lik. Hamma rasm aynan 320 px ga keltiriladi
            //    (kichik rasm kattalashtiriladi — shunda past sifatli nusxa xira chiqadi)
            val m = 320f / max(b.width, b.height)
            val w = max(8, (b.width * m).toInt())
            val hh = max(8, (b.height * m).toInt())
            val s = if (w != b.width) Bitmap.createScaledBitmap(b, w, hh, true) else b
            val p = IntArray(w * hh)
            s.getPixels(p, 0, w, 0, 0, w, hh)
            val g = DoubleArray(w * hh) { yorug(p[it]) }
            var yig = 0.0; var kv = 0.0; var kuydi = 0; var qora = 0
            for (v in g) {
                yig += v; kv += v * v
                if (v > 250) kuydi++
                if (v < 6) qora++
            }
            val ort = yig / g.size / 255.0
            val dispersiya = kv / g.size - (yig / g.size) * (yig / g.size)
            val kesildi = (kuydi + qora).toDouble() / g.size
            r.yoruglik = (1.0 - abs(ort - 0.48) * 1.4 - kesildi * 1.5).coerceIn(0.0, 1.0)

            // Laplasian dispersiyasi — kattaroq bo'lsa rasm tiniqroq
            var lYig = 0.0; var lKv = 0.0; var n = 0
            for (y in 1 until hh - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                val l = 4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]
                lYig += l; lKv += l * l; n++
            }
            if (n > 0) {
                val o = lYig / n
                // kontrastga bog'liq bo'lmasligi uchun umumiy dispersiyaga bo'linadi
                r.otkirlik = (lKv / n - o * o) / (dispersiya + 25.0)
            }
            if (s != b) s.recycle()
            r.tahlilQilindi = true
        } finally {
            b.recycle()
        }
    }

    private fun yorug(p: Int): Double =
        0.299 * ((p shr 16) and 255) + 0.587 * ((p shr 8) and 255) + 0.114 * (p and 255)

    suspend fun hammasiniTahlilQil(rasmlar: List<Rasm>, jarayon: (Int, Int) -> Unit) = coroutineScope {
        val soni = AtomicInteger(0)
        val sem = Semaphore(4)
        rasmlar.map { r ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    tahlil(r)
                    val n = soni.incrementAndGet()
                    if (n % 10 == 0 || n == rasmlar.size) withContext(Dispatchers.Main) { jarayon(n, rasmlar.size) }
                }
            }
        }.awaitAll()
    }

    // ---------------------------------------------------- guruhlash
    fun guruhla(rasmlar: List<Rasm>, d: Daraja): List<Guruh> {
        val r = rasmlar.filter { it.tahlilQilindi }
        val ota = IntArray(r.size) { it }
        fun top(x: Int): Int {
            var a = x
            while (ota[a] != a) { ota[a] = ota[ota[a]]; a = ota[a] }
            return a
        }
        fun birlashtir(a: Int, b: Int) { ota[top(a)] = top(b) }

        val oyna = 10 * 60 * 1000L   // 10 daqiqa ichida olinganlar
        for (i in r.indices) {
            val a = r[i]
            for (j in i + 1 until r.size) {
                val b = r[j]
                if (a.papkaId != b.papkaId) continue      // papkalar alohida tekshiriladi
                val vaqtFarqi = b.vaqt - a.vaqt
                val dh = java.lang.Long.bitCount(a.hash xor b.hash)
                val chegara = if (vaqtFarqi <= oyna) d.vaqtliChegara else d.umumiyChegara
                if (dh > chegara) continue
                if (abs(a.nisbat - b.nisbat) > 0.12f) continue
                if (rangFarqi(a, b) > d.rangChegara) continue
                if (!aniqTekshir(a, b, d.blokChegara)) continue
                birlashtir(i, j)
            }
        }
        val map = LinkedHashMap<Int, MutableList<Rasm>>()
        for (i in r.indices) map.getOrPut(top(i)) { ArrayList() }.add(r[i])
        return map.values.filter { it.size > 1 }.map { Guruh(it) }
            .sortedWith(compareBy<Guruh> { it.papka.lowercase() }.thenByDescending { it.rasmlar.first().vaqt })
    }

    private fun normal(k: ByteArray): FloatArray {
        var yig = 0.0; var kv = 0.0
        for (v in k) { val x = (v.toInt() and 255).toDouble(); yig += x; kv += x * x }
        val o = yig / k.size
        val sd = sqrt((kv / k.size - o * o).coerceAtLeast(0.0)) + 1e-6
        return FloatArray(k.size) { (((k[it].toInt() and 255) - o) / sd).toFloat() }
    }

    /**
     * Ikki rasmni 64x64 o'lchamda solishtiradi: avval ±4 piksel siljitib eng yaxshi moslikni topadi
     * (ketma-ket olingan suratlarda kamera ozgina siljiydi), keyin rasmni 7x7 bo'lakka bo'lib,
     * eng ko'p farq qilgan bo'lakka qaraydi. Bir xil fon/afishada boshqa odam bo'lsa — rad etiladi.
     */
    private fun aniqTekshir(a: Rasm, b: Rasm, blokChegara: Float): Boolean {
        val ka = a.kichik ?: return false
        val kb = b.kichik ?: return false
        val A = normal(ka); val B = normal(kb)
        val n = 64; val s = 4; val m = n - 2 * s   // 56
        var engYaxshi = Float.MAX_VALUE; var bdy = 0; var bdx = 0
        for (dy in -s..s) for (dx in -s..s) {
            var e = 0f
            for (y in 0 until m) {
                val ra = (s + dy + y) * n + s + dx
                val rb = (s + y) * n + s
                for (x in 0 until m) e += abs(A[ra + x] - B[rb + x])
            }
            if (e < engYaxshi) { engYaxshi = e; bdy = dy; bdx = dx }
        }
        val ortacha = engYaxshi / (m * m)
        if (ortacha > 0.45f) return false
        var maxBlok = 0f
        for (by in 0 until 7) for (bx in 0 until 7) {
            var e = 0f
            for (y in 0 until 8) {
                val ra = (s + bdy + by * 8 + y) * n + s + bdx + bx * 8
                val rb = (s + by * 8 + y) * n + s + bx * 8
                for (x in 0 until 8) e += abs(A[ra + x] - B[rb + x])
            }
            maxBlok = max(maxBlok, e / 64f)
        }
        return maxBlok <= blokChegara
    }

    /** Yorug'likka bog'liq bo'lmagan rang farqi (rang ulushlari bo'yicha, x1000). */
    private fun rangFarqi(a: Rasm, b: Rasm): Double {
        val sa = (a.rang[0] + a.rang[1] + a.rang[2] + 1).toDouble()
        val sb = (b.rang[0] + b.rang[1] + b.rang[2] + 1).toDouble()
        var y = 0.0
        for (i in 0..2) {
            val f = a.rang[i] / sa - b.rang[i] / sb
            y += f * f
        }
        return sqrt(y) * 1000
    }

    // ------------------------------------------------- yuz / ko'z tekshiruvi
    suspend fun yuzlarniTekshir(guruhlar: List<Guruh>, jarayon: (Int, Int) -> Unit) {
        val detektor = try {
            FaceDetection.getClient(
                FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                    .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                    .setMinFaceSize(0.12f)
                    .build()
            )
        } catch (e: Throwable) {
            return
        }
        val hammasi = guruhlar.flatMap { it.rasmlar }
        var n = 0
        for (r in hammasi) {
            n++
            val b = withContext(Dispatchers.IO) { kichikRasm(r.uri, 720) } ?: continue
            try {
                val yuzlar = detektor.process(InputImage.fromBitmap(b, 0)).await()
                r.yuzlarSoni = yuzlar.size
                if (yuzlar.isNotEmpty()) {
                    val kozlar = yuzlar.map { f ->
                        min(f.leftEyeOpenProbability ?: 0.7f, f.rightEyeOpenProbability ?: 0.7f)
                    }
                    r.kozOchiq = kozlar.average().toFloat()
                    r.tabassum = yuzlar.map { it.smilingProbability ?: 0.3f }.average().toFloat()
                }
            } catch (e: Throwable) {
                // Play xizmatlari bo'lmasa — yuz tekshiruvisiz davom etamiz
                r.yuzlarSoni = -1
            } finally {
                b.recycle()
            }
            if (n % 5 == 0 || n == hammasi.size) withContext(Dispatchers.Main) { jarayon(n, hammasi.size) }
        }
        detektor.close()
    }

    // ------------------------------------------------- ball qo'yish
    fun baholash(guruhlar: List<Guruh>) {
        for (g in guruhlar) {
            val rs = g.rasmlar
            val maxOtk = rs.maxOf { it.otkirlik }.coerceAtLeast(1e-6)
            val maxPx = rs.maxOf { it.eni.toLong() * it.boyi }.coerceAtLeast(1)
            val yuzBor = rs.any { it.yuzlarSoni > 0 }
            val maxYuz = rs.maxOf { it.yuzlarSoni }
            for (r in rs) {
                val otk = sqrt(r.otkirlik / maxOtk)                    // 0..1
                val olcham = sqrt((r.eni.toLong() * r.boyi).toDouble() / maxPx)
                val yuz = when {
                    !yuzBor -> 1.0
                    r.yuzlarSoni <= 0 -> 0.25
                    else -> {
                        val toliq = r.yuzlarSoni.toDouble() / maxYuz
                        0.6 * r.kozOchiq.coerceAtLeast(0f) + 0.15 * r.tabassum.coerceAtLeast(0f) + 0.25 * toliq
                    }
                }
                r.ball = 100 * if (yuzBor)
                    0.38 * otk + 0.17 * r.yoruglik + 0.12 * olcham + 0.33 * yuz
                else
                    0.58 * otk + 0.24 * r.yoruglik + 0.18 * olcham
            }
            val eng = g.engYaxshi
            for (r in rs) r.qoladi = (r === eng)
        }
    }

    // --------------------------------------------------- savat (Android 11+)
    fun savatdagilar(): List<Rasm> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val natija = ArrayList<Rasm>()
        val so = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Images.Media.DATE_ADDED} DESC")
        }
        val ustunlar = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE, MediaStore.Images.Media.DATE_ADDED,
        )
        try {
            cr.query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), ustunlar, so, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    natija += Rasm(
                        id, ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                        c.getString(1) ?: "", c.getLong(2), 0, 0, c.getLong(3) * 1000, "",
                    ).also { it.qoladi = true }
                }
            }
        } catch (e: Throwable) {
        }
        return natija
    }
}
