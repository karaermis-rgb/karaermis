package com.tanerhoca.tarayici

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Numaralı küçük sayfa resimleri şeridi (kamera ve inceleme ekranında ortak). */
class ThumbAdapter(
    private val pages: List<ScanPage>,
    private val thumbOf: (ScanPage) -> Bitmap?,
    private val onClick: (Int) -> Unit = {}
) : RecyclerView.Adapter<ThumbAdapter.VH>() {

    var selected = -1

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val img: ImageView = v.findViewById(R.id.imgThumb)
        val num: TextView = v.findViewById(R.id.txtNumber)
        val frame: View = v.findViewById(R.id.selFrame)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_thumb, parent, false))

    override fun getItemCount() = pages.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val p = pages[position]
        h.num.text = (position + 1).toString()
        h.img.setImageBitmap(thumbOf(p))
        h.frame.visibility = if (position == selected) View.VISIBLE else View.INVISIBLE
        h.itemView.setOnClickListener {
            val pos = h.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onClick(pos)
        }
    }
}
