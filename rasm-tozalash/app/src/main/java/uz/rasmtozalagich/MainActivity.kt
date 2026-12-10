package uz.rasmtozalagich

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.RecoverableSecurityException
import android.content.pm.PackageManager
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
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

class MainActivity : AppCompatActivity() {

    private lateinit var tahlilchi: Tahlilchi
    private lateinit var holat: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var sozlamalar: View
    private lateinit var skanerlash: MaterialButton
    private lateinit var royxat: RecyclerView
    private lateinit var pastki: View
    private lateinit var ochirish: MaterialButton
    private lateinit var tugma2: MaterialButton
    private lateinit var daraja: ChipGroup
    private lateinit var skrinshot: MaterialCheckBox
    private lateinit var toolbar: MaterialToolbar

    private var guruhlar = mutableListOf<Guruh>()
    private var guruhAdapter: GuruhAdapter? = null
    private var savatAdapter: SavatAdapter? = null
    private var savatRejimi = false
    private var ishlayapti = false
    private var kutilayotgan: List<Rasm> = emptyList()
    private var kutilayotganAmal = Amal.SAVATGA

    private enum class Amal { SAVATGA, TIKLASH, BUTUNLAY }

    // ------------------------------------------------------------ ruxsatlar
    private val ruxsatSorash = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { natija ->
        if (natija.values.any { it } || ruxsatBor()) skanerla()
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
        skanerlash = findViewById(R.id.skanerlash)
        royxat = findViewById(R.id.royxat)
        pastki = findViewById(R.id.pastki)
        ochirish = findViewById(R.id.ochirish)
        tugma2 = findViewById(R.id.tugma2)
        daraja = findViewById(R.id.daraja)
        skrinshot = findViewById(R.id.skrinshot)

        royxat.layoutManager = LinearLayoutManager(this)
        skanerlash.setOnClickListener {
            if (savatRejimi) savatniYop()
            if (ruxsatBor()) skanerla() else ruxsatSorash.launch(kerakliRuxsatlar())
        }
        ochirish.setOnClickListener { if (savatRejimi) savatdanOchir() else tanlanganlarniOchir() }
        tugma2.setOnClickListener { savatdanTikla() }
        toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.menu_savat -> { if (savatRejimi) savatniYop() else savatniOch(); true }
                R.id.menu_yordam -> { yordam(); true }
                else -> false
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (savatRejimi) savatniYop() else finish()
            }
        })
    }

    private fun tanlanganDaraja() = when (daraja.checkedChipId) {
        R.id.chip_qatiy -> Daraja.QATIY
        R.id.chip_keng -> Daraja.KENG
        else -> Daraja.ORTA
    }

    // ------------------------------------------------------------ skanerlash
    private fun skanerla() {
        if (ishlayapti) return
        ishlayapti = true
        skanerlash.isEnabled = false
        sozlamalar.visibility = View.GONE
        pastki.visibility = View.GONE
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        guruhlar.clear()
        guruhAdapter = null
        royxat.adapter = null
        holat.text = "Rasmlar ro'yxati olinmoqda..."

        lifecycleScope.launch {
            try {
                val rasmlar = withContext(Dispatchers.IO) { tahlilchi.rasmlarniOl(skrinshot.isChecked) }
                if (rasmlar.size < 2) {
                    holat.text = "Telefonda tekshiradigan rasm topilmadi."
                    return@launch
                }
                progress.isIndeterminate = false
                progress.max = rasmlar.size
                tahlilchi.hammasiniTahlilQil(rasmlar) { n, jami ->
                    progress.setProgressCompat(n, false)
                    holat.text = "1/2 · Rasmlar tahlil qilinmoqda: $n / $jami"
                }
                holat.text = "O'xshash rasmlar qidirilmoqda..."
                progress.isIndeterminate = true
                val topildi = withContext(Dispatchers.Default) { tahlilchi.guruhla(rasmlar, tanlanganDaraja()) }
                if (topildi.isEmpty()) {
                    holat.text = "${rasmlar.size} ta rasm tekshirildi. Bir xil rasmlar topilmadi — galereyangiz toza! 👍"
                    return@launch
                }
                progress.isIndeterminate = false
                tahlilchi.yuzlarniTekshir(topildi) { n, jami ->
                    progress.max = jami
                    progress.setProgressCompat(n, false)
                    holat.text = "2/2 · Yuzlar va ko'zlar tekshirilmoqda: $n / $jami"
                }
                withContext(Dispatchers.Default) { tahlilchi.baholash(topildi) }
                guruhlar = topildi.toMutableList()
                guruhAdapter = GuruhAdapter(guruhlar, { yangila() }, { katta(it) })
                royxat.adapter = guruhAdapter
                yangila()
                if (qismanRuxsat()) {
                    Snackbar.make(royxat, "Faqat siz tanlagan rasmlar tekshirildi. Hammasini tekshirish uchun ruxsatda «Barchasi»ni tanlang.", Snackbar.LENGTH_LONG).show()
                }
                holat.text = "${rasmlar.size} ta rasm tekshirildi. ${guruhlar.size} ta guruh topildi. " +
                        "Har guruhda eng sifatlisi ★ bilan belgilandi, qolganlari o'chiriladi."
            } catch (e: Throwable) {
                holat.text = "Xatolik: ${e.message}"
            } finally {
                ishlayapti = false
                progress.visibility = View.GONE
                skanerlash.isEnabled = true
                skanerlash.text = "Qayta tekshirish"
                sozlamalar.visibility = View.VISIBLE
            }
        }
    }

    private fun yangila() {
        if (savatRejimi) {
            val tanlangan = savatAdapter?.rasmlar?.filter { !it.qoladi } ?: emptyList()
            pastki.visibility = if ((savatAdapter?.rasmlar?.size ?: 0) > 0) View.VISIBLE else View.GONE
            val n = tanlangan.size
            tugma2.text = if (n > 0) "Tiklash ($n)" else "Tiklash"
            ochirish.text = if (n > 0) "Butunlay o'chirish ($n)" else "Hammasini tanlash"
            return
        }
        val och = guruhlar.flatMap { it.ochiriladi }
        pastki.visibility = if (guruhlar.isNotEmpty()) View.VISIBLE else View.GONE
        tugma2.visibility = View.GONE
        ochirish.isEnabled = och.isNotEmpty()
        ochirish.text = if (och.isEmpty()) "O'chiriladigan rasm yo'q"
        else "${och.size} ta rasmni o'chirish (${Formatter.formatShortFileSize(this, och.sumOf { it.hajm })})"
    }

    // ------------------------------------------------------------ o'chirish
    private fun tanlanganlarniOchir() {
        val och = guruhlar.flatMap { it.ochiriladi }
        if (och.isEmpty()) return
        val hammasiOchadi = guruhlar.filter { g -> g.rasmlar.all { !it.qoladi } }
        val ogohlantirish = if (hammasiOchadi.isNotEmpty())
            "\n\nDiqqat: ${hammasiOchadi.size} ta guruhda birorta ham rasm qolmaydi." else ""
        val matn = if (Build.VERSION.SDK_INT >= 30)
            "${och.size} ta rasm savatga o'tkaziladi. 30 kun ichida «Savat» bo'limidan tiklash mumkin, keyin o'zi butunlay o'chadi.$ogohlantirish"
        else "${och.size} ta rasm butunlay o'chiriladi. Buni ortga qaytarib bo'lmaydi.$ogohlantirish"
        AlertDialog.Builder(this)
            .setTitle("O'chirishni tasdiqlang")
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
                guruhAdapter?.guruhlar = guruhlar
                guruhAdapter?.notifyDataSetChanged()
                yangila()
                holat.text = if (guruhlar.isEmpty()) "Tayyor! $n ta rasm o'chirildi, $hajm joy bo'shadi."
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
        if (!ruxsatBor()) { ruxsatSorash.launch(kerakliRuxsatlar()); return }
        savatRejimi = true
        toolbar.title = "Savat"
        toolbar.menu.findItem(R.id.menu_savat)?.title = "Orqaga"
        sozlamalar.visibility = View.GONE
        skanerlash.visibility = View.GONE
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { tahlilchi.savatdagilar() }.toMutableList()
            holat.text = if (r.isEmpty()) "Savat bo'sh."
            else "Savatda ${r.size} ta rasm (${Formatter.formatShortFileSize(this@MainActivity, r.sumOf { it.hajm })}). " +
                    "Ular 30 kundan keyin o'zi o'chadi. Rasmlarni bosib tanlang."
            savatAdapter = SavatAdapter(r, { yangila() }, { katta(it) })
            royxat.layoutManager = GridLayoutManager(this@MainActivity, 3)
            royxat.adapter = savatAdapter
            tugma2.visibility = View.VISIBLE
            yangila()
        }
    }

    private fun savatniYop() {
        savatRejimi = false
        toolbar.title = "Rasm tozalagich"
        toolbar.menu.findItem(R.id.menu_savat)?.title = "Savat"
        skanerlash.visibility = View.VISIBLE
        sozlamalar.visibility = View.VISIBLE
        tugma2.visibility = View.GONE
        royxat.layoutManager = LinearLayoutManager(this)
        royxat.adapter = guruhAdapter
        holat.text = if (guruhlar.isEmpty()) "Bir xil rasmlarni topib, har guruhdan eng sifatlisini qoldiraman."
        else "${guruhlar.size} ta guruh. Har guruhda eng sifatlisi ★ bilan belgilangan."
        yangila()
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
                "1. «Rasmlarni tekshirish» — telefondagi barcha rasmlar ko'rib chiqiladi.\n\n" +
                "2. Bir xil yoki deyarli bir xil rasmlar guruhlarga ajratiladi (ketma-ket olingan suratlar, nusxalar).\n\n" +
                "3. Har guruhda eng sifatlisi tanlanadi: tiniqligi, yorug'ligi, o'lchami, yuzlar bo'lsa — ko'zlari ochiqligi va tabassumi hisobga olinadi. U ★ yashil ramka bilan belgilanadi.\n\n" +
                "4. Rasmni bossangiz — qoladi/o'chadi almashadi. Uzoq bossangiz — kattalashtirib ko'rasiz.\n\n" +
                "5. «O'chirish» — rasmlar savatga o'tadi (Android 11+). 30 kun ichida «Savat»dan tiklash yoki darhol butunlay o'chirib joy bo'shatish mumkin.\n\n" +
                "O'xshashlik darajasi:\n• Juda o'xshash — faqat deyarli bir xil rasmlar\n• O'rtacha — tavsiya etiladi\n• Keng — bir joyda olingan o'xshash rasmlar ham\n\n" +
                "Rasmlar hech qayerga yuborilmaydi — hammasi telefonning o'zida tekshiriladi."
            )
            .setPositiveButton("Tushunarli", null)
            .show()
    }
}
