package app.cnctv.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.recyclerview.widget.RecyclerView
import app.cnctv.R
import app.cnctv.ui.AccentStyler

data class MenuItem(
    val id: String,
    val title: String,
    @DrawableRes val iconRes: Int,
    val countLabel: String = ""
)

class MenuAdapter(
    private val onItemClick: (MenuItem) -> Unit
) : RecyclerView.Adapter<MenuAdapter.Holder>() {

    private var items: List<MenuItem> = emptyList()
    private var accentColor: Int = Color.parseColor("#0A84FF")

    fun setAccentColor(color: Int) {
        if (accentColor == color) return
        accentColor = color
        notifyDataSetChanged()
    }

    fun submitList(newItems: List<MenuItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_menu_row, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val r = 24f * holder.itemView.resources.displayMetrics.density
        holder.itemView.background = AccentStyler.pillBackground(accentColor, r)
        holder.title.setTextColor(AccentStyler.pillTextColor(accentColor))
        holder.icon.setImageResource(item.iconRes)
        holder.icon.imageTintList = AccentStyler.pillTextColor(accentColor)
        holder.title.text = item.title
        holder.count.text = item.countLabel
        holder.count.setTextColor(AccentStyler.pillTextColor(accentColor, Color.parseColor("#99FFFFFF")))
        holder.count.visibility = if (item.countLabel.isEmpty()) View.GONE else View.VISIBLE
        holder.itemView.setOnClickListener { onItemClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.menuItemIcon)
        val title: TextView = view.findViewById(R.id.menuItemTitle)
        val count: TextView = view.findViewById(R.id.menuItemCount)
    }
}
