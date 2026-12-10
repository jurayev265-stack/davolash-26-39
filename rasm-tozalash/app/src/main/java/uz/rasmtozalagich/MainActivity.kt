package uz.rasmtozalagich

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.RecoverableSecurityException
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

class MainActivity : AppCompatActivity() {

    private enum class Rejim { BOSH, PAPKALAR, NATIJA, SAVAT }
    private enum class Amal { SAVATGA, TIKLASH, BUTUNLAY }

    private lateinit var tahlilchi: Tahlilchi
    private lateinit var holat: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var sozlamalar: View
    private lateinit var asosiyTugma: MaterialButton
    private lateinit var royxat: RecyclerView
    private lateinit var pastki: View
    private lateinit var ongTugma: MaterialButton
    private lateinit var chapTugma: MaterialButton
    private lateinit var daraja: ChipGroup
    private lateinit var toolbar: MaterialToolbar

    private var rejim = Rejim.BOSH
    private var oldingiRejim = Rejim.BOSH
    private var papkalar: List<Papka> = emptyList()
    private var guruhlar = mutableListOf<Guruh>()
    private var papkaAdapter: PapkaAdapter? = null
    private var guruhAdapter: GuruhAdapter? = null
    private var savatAdapter: SavatAdapter? = null
    private var ishlayapti = false
    private var kutilayotgan: List<Rasm> = emptyList()
    private var kutilayotganAmal = Amal.SAVATGA

    // ------------------------------------------------------------ ruxsatlar
    private val ruxsatSorash = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { natija ->
        if (natija.values.any { it } || ruxsatBor()) papkalarniKorsat()
        else holat.text = "Rasmlarni ko'rish uchun ruxsat kerak. Sozlamalar → Ilovalar → Rasm tozalagich → Ruxsatlar."
    }

    private val tizimSorovi = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { natija ->
        if (natija.resultCode == Activity.RESULT_OK) amalBajarildi()
        else Snackbar.make(royxat, "Bekor qilindi", Snackbar.LENGTH_SHORT).show()
    }

    private fun kerakliRuxsatlar(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        Build.VERSION.SDK_INT >= 30 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun ruxsat(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun ruxsatBor(): Boolean = when {
        Build.VERSION.SDK_INT >= 34 ->
            ruxsat(Manifest.permission.READ_MEDIA_IMAGES) || ruxsat(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> ruxsat(Manifest.permission.READ_MEDIA_IMAGES)
        else -> ruxsat(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun qismanRuxsat() = Build.VERSION.SDK_INT >= 34 &&
            !ruxsat(Manifest.permission.READ_MEDIA_IMAGES) &&
            ruxsat(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

    // ------------------------------------------------------------ boshlanish
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        tahlilchi = Tahlilchi(contentResolver)
        toolbar = findViewById(R.id.toolbar)
        holat = findViewById(R.id.holat)
        progress = findViewById(R.id.progress)
        sozlamalar = findViewById(R.id.sozlamalar)
        asosiyTugma = findViewById(R.id.skanerlash)
        royxat = findViewById(R.id.royxat)
        pastki = findViewById(R.id.pastki)
        ongTugma = findViewById(R.id.ochirish)
        chapTugma = findViewById(R.id.tugma2)
        daraja = findViewById(R.id.daraja)

        royxat.layoutManager = LinearLayoutManager(this)
        sozlamalar.visibility = View.GONE

        asosiyTugma.setOnClickListener {
            if (ruxsatBor()) papkalarniKorsat() else ruxsatSorash.launch(kerakliRuxsatlar())
        }
        chapTugma.setOnClickListener {
            when (rejim) {
                Rejim.PAPKALAR -> hammaPapkalar()
                Rejim.NATIJA -> hammasiniBelgila()
                Rejim.SAVAT -> savatdanTikla()
                else -> {}
            }
        }
        ongTugma.setOnClickListener {
            when (rejim) {
                Rejim.PAPKALAR -> skanerla()
                Rejim.NATIJA -> tanlanganlarniOchir()
                Rejim.SAVAT -> savatdanOchir()
                else -> {}
            }
        }
        toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.menu_savat -> { if (rejim == Rejim.SAVAT) savatniYop() else savatniOch(); true }
                R.id.menu_yordam -> { yordam(); true }
                else -> false
            }
        }
        toolbar.setNavigationOnClickListener { orqaga() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = orqaga()
        })

        if (ruxsatBor()) papkalarniKorsat()
    }

    private fun orqaga() {
        when (rejim) {
            Rejim.SAVAT -> savatniYop()
            Rejim.NATIJA -> if (!ishlayapti) papkaRejimi()
            else -> finish()
        }
    }

    private fun tanlanganDaraja() = when (daraja.checkedChipId) {
        R.id.chip_qatiy -> Daraja.QATIY
        R.id.chip_keng -> Daraja.KENG
        else -> Daraja.ORTA
    }

    private fun orqagaTugmasi(bor: Boolean) {
        if (bor) {
            toolbar.setNavigationIcon(R.drawable.ic_orqaga)
        } else toolbar.navigationIcon = null
    }

    // ------------------------------------------------------------ 1. papkalar
    private fun papkalarniKorsat() {
        if (ishlayapti) return
        ishlayapti = true
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        holat.text = "Papkalar o'qilmoqda..."
        lifecycleScope.launch {
            try {
                val eski = papkalar.filter { it.tanlangan }.map { it.id }.toSet()
                papkalar = withContext(Dispatchers.IO) { tahlilchi.papkalar() }
                papkalar.forEach { it.tanlangan = it.id in eski }
                papkaAdapter = PapkaAdapter(papkalar) { yangila() }
            } catch (e: Throwable) {
                holat.text = "Xatolik: ${e.message}"
            } finally {
                ishlayapti = false
                progress.visibility = View.GONE
            }
            papkaRejimi()
            if (qismanRuxsat()) Snackbar.make(royxat,
                "Faqat siz tanlagan rasmlar ko'rinmoqda. Hammasi uchun ruxsatda «Barchasiga ruxsat»ni tanlang.",
                Snackbar.LENGTH_LONG).show()
        }
    }

    private fun papkaRejimi() {
        rejim = Rejim.PAPKALAR
        papkaAdapter?.notifyDataSetChanged()
        toolbar.title = "Papkani tanlang"
        orqagaTugmasi(false)
        asosiyTugma.visibility = View.GONE
        sozlamalar.visibility = View.VISIBLE
        holat.text = if (papkalar.isEmpty()) "Telefonda rasm topilmadi."
        else "${papkalar.size} ta papka. Tekshiriladigan papkalarni bosib belgilang."
        royxat.layoutManager = GridLayoutManager(this, 2)
        royxat.adapter = papkaAdapter
        yangila()
    }

    private fun hammaPapkalar() {
        val hammasi = papkalar.all { it.tanlangan }
        papkalar.forEach { it.tanlangan = !hammasi }
        papkaAdapter?.notifyDataSetChanged()
        yangila()
    }

    // ------------------------------------------------------------ 2. tekshirish
    private fun skanerla() {
        val tanlangan = papkalar.filter { it.tanlangan }
        if (ishlayapti || tanlangan.isEmpty()) return
        val rasmlar = tanlangan.flatMap { it.rasmlar }.sortedBy { it.vaqt }
        rasmlar.forEach { it.qoladi = true }
        ishlayapti = true
        rejim = Rejim.NATIJA
        toolbar.title = if (tanlangan.size == 1) tanlangan[0].nomi else "${tanlangan.size} ta papka"
        orqagaTugmasi(true)
        sozlamalar.visibility = View.GONE
        pastki.visibility = View.GONE
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = false
        progress.max = rasmlar.size
        progress.setProgressCompat(0, false)
        guruhlar.clear()
        guruhAdapter = null
        royxat.layoutManager = LinearLayoutManager(this)
        royxat.adapter = null

        lifecycleScope.launch {
            try {
                tahlilchi.hammasiniTahlilQil(rasmlar) { n, jami ->
                    progress.setProgressCompat(n, false)
                    holat.text = "1/2 · Rasmlar tahlil qilinmoqda: $n / $jami"
                }
                holat.text = "O'xshash rasmlar qidirilmoqda..."
                progress.isIndeterminate = true
                val topildi = withContext(Dispatchers.Default) { tahlilchi.guruhla(rasmlar, tanlanganDaraja()) }
                if (topildi.isEmpty()) {
                    holat.text = "${rasmlar.size} ta rasm tekshirildi. Bir xil rasmlar topilmadi — bu papka toza! 👍"
                    return@launch
                }
                progress.isIndeterminate = false
                tahlilchi.yuzlarniTekshir(topildi) { n, jami ->
                    progress.max = jami
                    progress.setProgressCompat(n, false)
                    holat.text = "2/2 · Eng yaxshisi tanlanmoqda: $n / $jami"
                }
                withContext(Dispatchers.Default) { tahlilchi.baholash(topildi) }
                guruhlar = topildi.toMutableList()
                guruhAdapter = GuruhAdapter(guruhlar, { yangila() }, { katta(it) })
                royxat.adapter = guruhAdapter
                natijaMatni(rasmlar.size)
            } catch (e: Throwable) {
                holat.text = "Xatolik: ${e.message}"
            } finally {
                ishlayapti = false
                progress.visibility = View.GONE
                asosiyTugma.visibility = View.GONE
                yangila()
            }
        }
    }

    private fun natijaMatni(jami: Int? = null) {
        val och = guruhlar.flatMap { it.ochiriladi }
        val bosh = if (jami != null) "$jami ta rasm tekshirildi. " else ""
        holat.text = if (guruhlar.isEmpty()) "${bosh}Bir xil rasmlar qolmadi. 👍"
        else "$bosh${guruhlar.size} ta guruhda bir xil rasmlar bor. Har guruhda eng sifatlisi ★ qoladi, " +
                "qolgan ${och.size} tasi o'chirishga belgilandi. Pastdagi tugmani bossangiz hammasi birdan o'chadi."
    }

    private fun hammasiniBelgila() {
        val hammasiBelgili = guruhlar.all { g -> g.rasmlar.all { it.qoladi == (it === g.engYaxshi) } }
        for (g in guruhlar) {
            val eng = g.engYaxshi
            for (r in g.rasmlar) r.qoladi = if (hammasiBelgili) true else (r === eng)
        }
        guruhAdapter?.notifyDataSetChanged()
        yangila()
        natijaMatni()
    }

    private fun yangila() {
        when (rejim) {
            Rejim.BOSH -> pastki.visibility = View.GONE
            Rejim.PAPKALAR -> {
                pastki.visibility = if (papkalar.isEmpty()) View.GONE else View.VISIBLE
                chapTugma.visibility = View.VISIBLE
                val t = papkalar.filter { it.tanlangan }
                chapTugma.text = if (papkalar.isNotEmpty() && papkalar.all { it.tanlangan }) "Bekor qilish" else "Hammasi"
                ongTugma.isEnabled = t.isNotEmpty()
                ongTugma.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.asosiy))
                ongTugma.text = if (t.isEmpty()) "Papkani belgilang"
                else "Tekshirish (${t.sumOf { it.rasmlar.size }} ta rasm)"
            }
            Rejim.NATIJA -> {
                pastki.visibility = if (guruhlar.isNotEmpty() && !ishlayapti) View.VISIBLE else View.GONE
                chapTugma.visibility = View.VISIBLE
                val hammasiBelgili = guruhlar.all { g -> g.rasmlar.all { it.qoladi == (it === g.engYaxshi) } }
                chapTugma.text = if (hammasiBelgili) "Belgini olish" else "Hammasini belgilash"
                val och = guruhlar.flatMap { it.ochiriladi }
                ongTugma.isEnabled = och.isNotEmpty()
                ongTugma.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.qizil))
                ongTugma.text = if (och.isEmpty()) "Belgilangan rasm yo'q"
                else "Hammasini o'chirish: ${och.size} ta (${Formatter.formatShortFileSize(this, och.sumOf { it.hajm })})"
            }
            Rejim.SAVAT -> {
                val r = savatAdapter?.rasmlar ?: emptyList()
                pastki.visibility = if (r.isNotEmpty()) View.VISIBLE else View.GONE
                chapTugma.visibility = View.VISIBLE
                val n = r.count { !it.qoladi }
                chapTugma.text = if (n > 0) "Tiklash ($n)" else "Tiklash"
                ongTugma.isEnabled = true
                ongTugma.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.qizil))
                ongTugma.text = if (n > 0) "Butunlay o'chirish ($n)" else "Hammasini tanlash"
            }
        }
    }

    // ------------------------------------------------------------ 3. o'chirish
    private fun tanlanganlarniOchir() {
        val och = guruhlar.flatMap { it.ochiriladi }
        if (och.isEmpty()) return
        val hammasiOchadi = guruhlar.filter { g -> g.rasmlar.all { !it.qoladi } }
        val ogohlantirish = if (hammasiOchadi.isNotEmpty())
            "\n\nDiqqat: ${hammasiOchadi.size} ta guruhda birorta ham rasm qolmaydi." else ""
        val matn = if (Build.VERSION.SDK_INT >= 30)
            "${och.size} ta rasm o'chiriladi (${Formatter.formatShortFileSize(this, och.sumOf { it.hajm })}). " +
                    "Har guruhning eng yaxshi rasmi qoladi.\n\nO'chirilganlar savatga tushadi — 30 kun ichida «Savat»dan tiklash mumkin.$ogohlantirish"
        else "${och.size} ta rasm butunlay o'chiriladi. Buni ortga qaytarib bo'lmaydi.$ogohlantirish"
        AlertDialog.Builder(this)
            .setTitle("Hammasini o'chirish")
            .setMessage(matn)
            .setPositiveButton("O'chirish") { _, _ -> bajar(och, Amal.SAVATGA) }
            .setNegativeButton("Bekor qilish", null)
            .show()
    }

    private fun bajar(rasmlar: List<Rasm>, amal: Amal) {
        kutilayotgan = rasmlar
        kutilayotganAmal = amal
        val urilar = rasmlar.map { it.uri }
        if (Build.VERSION.SDK_INT >= 30) {
            val pi = when (amal) {
                Amal.SAVATGA -> MediaStore.createTrashRequest(contentResolver, urilar, true)
                Amal.TIKLASH -> MediaStore.createTrashRequest(contentResolver, urilar, false)
                Amal.BUTUNLAY -> MediaStore.createDeleteRequest(contentResolver, urilar)
            }
            tizimSorovi.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            return
        }
        // Android 10 va undan eskilar: to'g'ridan-to'g'ri o'chiramiz
        lifecycleScope.launch {
            var ochdi = 0
            var sorov: android.content.IntentSender? = null
            withContext(Dispatchers.IO) {
                for (r in rasmlar) {
                    try {
                        if (contentResolver.delete(r.uri, null, null) > 0) ochdi++
                    } catch (e: SecurityException) {
                        if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException && sorov == null)
                            sorov = e.userAction.actionIntent.intentSender
                    }
                }
            }
            val s = sorov
            if (ochdi == 0 && s != null) {
                tizimSorovi.launch(IntentSenderRequest.Builder(s).build())
            } else amalBajarildi()
        }
    }

    private fun amalBajarildi() {
        val n = kutilayotgan.size
        val hajm = Formatter.formatShortFileSize(this, kutilayotgan.sumOf { it.hajm })
        when (kutilayotganAmal) {
            Amal.SAVATGA -> {
                val ketdi = kutilayotgan.toHashSet()
                for (g in guruhlar) g.rasmlar.removeAll(ketdi)
                guruhlar.removeAll { it.rasmlar.size < 2 }
                for (p in papkalar) p.rasmlar.removeAll(ketdi)
                guruhAdapter?.guruhlar = guruhlar
                guruhAdapter?.notifyDataSetChanged()
                yangila()
                holat.text = if (guruhlar.isEmpty()) "Tayyor! $n ta rasm o'chirildi, $hajm joy bo'shadi. 🎉"
                else "$n ta rasm o'chirildi. Yana ${guruhlar.size} ta guruh qoldi."
                Snackbar.make(royxat, "$n ta rasm o'chirildi ($hajm)", Snackbar.LENGTH_LONG).also { sb ->
                    if (Build.VERSION.SDK_INT >= 30) sb.setAction("Savat") { savatniOch() }
                }.show()
            }
            Amal.TIKLASH, Amal.BUTUNLAY -> {
                Snackbar.make(royxat,
                    if (kutilayotganAmal == Amal.TIKLASH) "$n ta rasm galereyaga qaytarildi"
                    else "$n ta rasm butunlay o'chirildi, $hajm joy bo'shadi",
                    Snackbar.LENGTH_LONG).show()
                savatniOch()
            }
        }
        kutilayotgan = emptyList()
    }

    // ------------------------------------------------------------ savat
    private fun savatniOch() {
        if (Build.VERSION.SDK_INT < 30) {
            Toast.makeText(this, "Savat Android 11 va undan yangi telefonlarda bor", Toast.LENGTH_LONG).show()
            return
        }
        if (ishlayapti) return
        if (!ruxsatBor()) { ruxsatSorash.launch(kerakliRuxsatlar()); return }
        if (rejim != Rejim.SAVAT) oldingiRejim = rejim
        rejim = Rejim.SAVAT
        toolbar.title = "Savat"
        orqagaTugmasi(true)
        toolbar.menu.findItem(R.id.menu_savat)?.isVisible = false
        sozlamalar.visibility = View.GONE
        asosiyTugma.visibility = View.GONE
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { tahlilchi.savatdagilar() }.toMutableList()
            holat.text = if (r.isEmpty()) "Savat bo'sh."
            else "Savatda ${r.size} ta rasm (${Formatter.formatShortFileSize(this@MainActivity, r.sumOf { it.hajm })}). " +
                    "Ular 30 kundan keyin o'zi o'chadi. Rasmlarni bosib tanlang."
            savatAdapter = SavatAdapter(r, { yangila() }, { katta(it) })
            royxat.layoutManager = GridLayoutManager(this@MainActivity, 3)
            royxat.adapter = savatAdapter
            yangila()
        }
    }

    private fun savatniYop() {
        toolbar.menu.findItem(R.id.menu_savat)?.isVisible = true
        when (oldingiRejim) {
            Rejim.NATIJA -> {
                rejim = Rejim.NATIJA
                toolbar.title = "Natija"
                orqagaTugmasi(true)
                royxat.layoutManager = LinearLayoutManager(this)
                royxat.adapter = guruhAdapter
                natijaMatni()
                yangila()
            }
            Rejim.PAPKALAR -> papkaRejimi()
            else -> {
                rejim = Rejim.BOSH
                toolbar.title = "Rasm tozalagich"
                orqagaTugmasi(false)
                asosiyTugma.visibility = View.VISIBLE
                royxat.adapter = null
                holat.text = "Galereyadagi papkani tanlang — undagi bir xil rasmlarni topib, har guruhdan eng sifatlisini qoldiraman."
                yangila()
            }
        }
    }

    private fun savatdanOchir() {
        val a = savatAdapter ?: return
        val tanlangan = a.rasmlar.filter { !it.qoladi }
        if (tanlangan.isEmpty()) {           // "Hammasini tanlash"
            a.rasmlar.forEach { it.qoladi = false }
            a.notifyDataSetChanged()
            yangila()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Butunlay o'chirish")
            .setMessage("${tanlangan.size} ta rasm butunlay o'chiriladi. Buni ortga qaytarib bo'lmaydi.")
            .setPositiveButton("O'chirish") { _, _ -> bajar(tanlangan, Amal.BUTUNLAY) }
            .setNegativeButton("Bekor qilish", null)
            .show()
    }

    private fun savatdanTikla() {
        val tanlangan = savatAdapter?.rasmlar?.filter { !it.qoladi } ?: return
        if (tanlangan.isEmpty()) {
            Toast.makeText(this, "Avval tiklanadigan rasmlarni bosib tanlang", Toast.LENGTH_SHORT).show()
            return
        }
        bajar(tanlangan, Amal.TIKLASH)
    }

    // ------------------------------------------------------------ kattalashtirish
    private fun katta(r: Rasm) {
        val d = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val img = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        Glide.with(this).load(r.uri).fitCenter().into(img)
        val t = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(32, 24, 32, 40)
            val qismlar = mutableListOf(
                r.nomi,
                "${r.eni}×${r.boyi} · ${Formatter.formatShortFileSize(this@MainActivity, r.hajm)} · " +
                        DateFormat.format("dd.MM.yyyy HH:mm:ss", Date(r.vaqt)),
            )
            if (r.tahlilQilindi) {
                var s = "Ball: ${r.ball.toInt()} · Yorug'lik: ${(r.yoruglik * 100).toInt()}%"
                if (r.yuzlarSoni > 0) s += " · Yuz: ${r.yuzlarSoni} · Ko'z ochiq: ${(r.kozOchiq * 100).toInt()}%"
                qismlar += s
                qismlar += if (r.qoladi) "✓ Qoladi" else "✕ O'chiriladi"
            }
            text = qismlar.joinToString("\n")
        }
        l.addView(img)
        l.addView(t)
        l.setOnClickListener { d.dismiss() }
        img.setOnClickListener { d.dismiss() }
        d.setContentView(l)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        d.show()
    }

    private fun yordam() {
        AlertDialog.Builder(this)
            .setTitle("Qanday ishlaydi?")
            .setMessage(
                "1. Galereyangizdagi papkalar chiqadi. Kerakli papkani (bir nechtasini ham) bosib belgilang va «Tekshirish»ni bosing.\n\n" +
                "2. Har papka alohida tekshiriladi: bir xil yoki deyarli bir xil rasmlar guruhlarga ajratiladi.\n\n" +
                "3. Har guruhda eng sifatlisi ★ bilan qoladi (tiniqligi, yorug'ligi, o'lchami, ko'zlar ochiqligi hisobga olinadi). Qolganlari avtomatik o'chirishga belgilanadi.\n\n" +
                "4. «Hammasini o'chirish» — belgilangan hamma rasm birdan o'chadi. Birortasini qoldirmoqchi bo'lsangiz, ustiga bosing. Uzoq bossangiz — kattalashadi.\n\n" +
                "5. O'chirilganlar savatga tushadi (Android 11+). 30 kun ichida «Savat»dan tiklash mumkin.\n\n" +
                "O'xshashlik darajasi:\n• Juda o'xshash — faqat deyarli bir xil rasmlar\n• O'rtacha — tavsiya etiladi\n• Keng — bir joyda olingan o'xshash rasmlar ham\n\n" +
                "Rasmlar hech qayerga yuborilmaydi — hammasi telefonning o'zida tekshiriladi."
            )
            .setPositiveButton("Tushunarli", null)
            .show()
    }
}
