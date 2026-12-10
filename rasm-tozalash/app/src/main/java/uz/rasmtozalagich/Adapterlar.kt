package uz.rasmtozalagich

import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import java.util.Date

/** Bitta rasm katakchasini to'ldiradi (guruhlarda ham, savatda ham ishlatiladi). */
fun rasmKatagi(v: View, r: Rasm, engYaxshi: Boolean, savat: Boolean) {
    val img = v.findViewById<ImageView>(R.id.rasm)
    val ramka = v.findViewById<View>(R.id.ramka)
    val nishon = v.findViewById<TextView>(R.id.nishon)
    val ball = v.findViewById<TextView>(R.id.ball)
    val ctx = v.context
    Glide.with(img).load(r.uri).centerCrop().into(img)

    if (savat) {
        val tanlandi = !r.qoladi
        ramka.background = if (tanlandi) ContextCompat.getDrawable(ctx, R.drawable.ramka_yashil) else null
        nishon.visibility = if (tanlandi) View.VISIBLE else View.GONE
        nishon.text = "✓ Tanlandi"
        nishon.setTextColor(ContextCompat.getColor(ctx, R.color.yashil))
        ball.visibility = View.VISIBLE
        ball.text = Formatter.formatShortFileSize(ctx, r.hajm)
        return
    }

    ball.visibility = View.VISIBLE
    ball.text = "${r.ball.toInt()} ball"
    nishon.visibility = View.VISIBLE
    when {
        r.qoladi && engYaxshi -> {
            ramka.background = ContextCompat.getDrawable(ctx, R.drawable.ramka_yashil)
            nishon.text = "★ Eng yaxshi"
            nishon.setTextColor(ContextCompat.getColor(ctx, R.color.yashil))
        }
        r.qoladi -> {
            ramka.background = ContextCompat.getDrawable(ctx, R.drawable.ramka_yashil)
            nishon.text = "Qoladi"
            nishon.setTextColor(ContextCompat.getColor(ctx, R.color.yashil))
        }
        else -> {
            ramka.background = ContextCompat.getDrawable(ctx, R.drawable.ramka_qizil)
            nishon.text = "✕ O'chadi"
            nishon.setTextColor(ContextCompat.getColor(ctx, R.color.qizil))
        }
    }
}

class GuruhAdapter(
    var guruhlar: MutableList<Guruh>,
    private val ozgardi: () -> Unit,
    private val korish: (Rasm) -> Unit,
) : RecyclerView.Adapter<GuruhAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val sarlavha: TextView = v.findViewById(R.id.sarlavha)
        val izoh: TextView = v.findViewById(R.id.izoh)
        val rasmlar: LinearLayout = v.findViewById(R.id.rasmlar)
    }

    override fun onCreateViewHolder(p: ViewGroup, t: Int) =
        VH(LayoutInflater.from(p.context).inflate(R.layout.item_group, p, false))

    override fun getItemCount() = guruhlar.size

    override fun onBindViewHolder(h: VH, pos: Int) {
        val g = guruhlar[pos]
        val ctx = h.itemView.context
        val sana = DateFormat.format("dd.MM.yyyy HH:mm", Date(g.rasmlar.first().vaqt))
        h.sarlavha.text = "${pos + 1}-guruh · ${g.rasmlar.size} ta rasm · $sana"
        val och = g.ochiriladi
        h.izoh.text = if (och.isEmpty()) "Hammasi qoladi"
        else "${och.size} ta o'chadi · ${Formatter.formatShortFileSize(ctx, och.sumOf { it.hajm })} bo'shaydi. " +
                "Bosib tanlovni o'zgartiring, uzoq bosib kattalashtiring."
        val eng = g.engYaxshi
        h.rasmlar.removeAllViews()
        val inf = LayoutInflater.from(ctx)
        for (r in g.rasmlar.sortedByDescending { it.ball }) {
            val v = inf.inflate(R.layout.item_photo, h.rasmlar, false)
            rasmKatagi(v, r, r === eng, false)
            v.setOnClickListener {
                r.qoladi = !r.qoladi
                notifyItemChanged(h.bindingAdapterPosition)
                ozgardi()
            }
            v.setOnLongClickListener { korish(r); true }
            h.rasmlar.addView(v)
        }
    }
}

class SavatAdapter(
    var rasmlar: MutableList<Rasm>,
    private val ozgardi: () -> Unit,
    private val korish: (Rasm) -> Unit,
) : RecyclerView.Adapter<SavatAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v)

    override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
        val v = LayoutInflater.from(p.context).inflate(R.layout.item_photo, p, false)
        v.layoutParams = (v.layoutParams as ViewGroup.MarginLayoutParams).apply {
            width = ViewGroup.LayoutParams.MATCH_PARENT
        }
        return VH(v)
    }

    override fun getItemCount() = rasmlar.size

    override fun onBindViewHolder(h: VH, pos: Int) {
        val r = rasmlar[pos]
        rasmKatagi(h.itemView, r, false, true)
        h.itemView.setOnClickListener {
            r.qoladi = !r.qoladi
            notifyItemChanged(h.bindingAdapterPosition)
            ozgardi()
        }
        h.itemView.setOnLongClickListener { korish(r); true }
    }
}
