package app.cnctv.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import app.cnctv.R
import app.cnctv.data.model.Channel
import app.cnctv.data.model.EpgNowNext
import app.cnctv.ui.AccentStyler
import app.cnctv.ui.image.ThumbLoader

class ChannelAdapter(
    private val thumbLoader: ThumbLoader,
    private val onChannelClick: (Channel) -> Unit,
    private val onChannelLongClick: (Channel) -> Unit,
    private val epgLookup: ((Channel) -> EpgNowNext?)? = null
) : RecyclerView.Adapter<ChannelAdapter.Holder>() {

    private var channels: List<Channel> = emptyList()
    private var playingNormalizedName: String? = null
    private var favourites: Set<String> = emptySet()
    private var accentColor: Int = Color.parseColor("#0A84FF")

    fun setAccentColor(color: Int) {
        if (accentColor == color) return
        accentColor = color
        notifyDataSetChanged()
    }

    fun submit(
        newChannels: List<Channel>,
        playingName: String?,
        favSet: Set<String>
    ) {
        channels = newChannels
        playingNormalizedName = playingName
        favourites = favSet
        notifyDataSetChanged()
    }

    fun updateState(playingName: String?, favSet: Set<String>) {
        playingNormalizedName = playingName
        favourites = favSet
        if (channels.isNotEmpty()) {
            notifyItemRangeChanged(0, channels.size, PAYLOAD_STATE)
        }
    }

    fun refreshEpgLabels() {
        if (channels.isNotEmpty()) {
            notifyItemRangeChanged(0, channels.size, PAYLOAD_EPG)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel_row, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        val ch = channels[position]
        if (payloads.contains(PAYLOAD_STATE)) {
            holder.liveDot.visibility =
                if (ch.normalizedName == playingNormalizedName) View.VISIBLE else View.INVISIBLE
            holder.favIcon.visibility =
                if (ch.normalizedName in favourites) View.VISIBLE else View.GONE
            return
        }
        if (payloads.contains(PAYLOAD_EPG)) {
            holder.meta.text = formatMetaLine(ch)
            return
        }
        onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val ch = channels[position]
        val r = 10f * holder.itemView.resources.displayMetrics.density
        holder.itemView.background = AccentStyler.pillBackground(accentColor, r, Color.parseColor("#1EFFFFFF"))
        holder.name.setTextColor(AccentStyler.pillTextColor(accentColor))
        holder.number.setTextColor(AccentStyler.pillTextColor(accentColor, Color.parseColor("#B8FFFFFF")))
        holder.meta.setTextColor(AccentStyler.pillTextColor(accentColor, Color.parseColor("#99FFFFFF")))

        holder.number.text = ch.number.toString()
        holder.name.text = ch.name
        holder.meta.text = formatMetaLine(ch)
        holder.hdBadge.visibility = if (ch.isHd) View.VISIBLE else View.GONE
        holder.liveDot.visibility =
            if (ch.normalizedName == playingNormalizedName) View.VISIBLE else View.INVISIBLE
        holder.favIcon.visibility =
            if (ch.normalizedName in favourites) View.VISIBLE else View.GONE

        thumbLoader.load(holder.thumb, ch.poster, 176, 100)

        holder.itemView.setOnClickListener { onChannelClick(ch) }
        holder.itemView.setOnLongClickListener {
            onChannelLongClick(ch)
            true
        }
    }

    private fun formatMetaLine(ch: Channel): String {
        val base = "${ch.category} • ${ch.languages.joinToString(", ")}"
        val nowTitle = epgLookup?.invoke(ch)?.now?.title?.takeIf { it.isNotBlank() }
        return if (nowTitle != null) "Now: $nowTitle • $base" else base
    }

    override fun getItemCount(): Int = channels.size

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val liveDot: View = view.findViewById(R.id.channelLiveDot)
        val number: TextView = view.findViewById(R.id.channelNumber)
        val thumb: ImageView = view.findViewById(R.id.channelThumb)
        val name: TextView = view.findViewById(R.id.channelName)
        val meta: TextView = view.findViewById(R.id.channelMeta)
        val hdBadge: TextView = view.findViewById(R.id.channelHdBadge)
        val favIcon: ImageView = view.findViewById(R.id.channelFavIcon)
    }

    companion object {
        private const val PAYLOAD_STATE = "state"
        private const val PAYLOAD_EPG = "epg"
    }
}
