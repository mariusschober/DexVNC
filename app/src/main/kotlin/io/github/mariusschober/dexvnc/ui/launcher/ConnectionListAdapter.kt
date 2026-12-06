package io.github.mariusschober.dexvnc.ui.launcher

import android.content.res.ColorStateList
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.ui.design.ConnectionLook

/**
 * One tile per saved computer. Stable ids keep focus on the same tile across refreshes.
 * [onActivate] is a click or Enter, [onMenu] a right-click or the tile's ⋮ button,
 * [onFocused] reports the focused tile.
 */
class ConnectionListAdapter(
    private val onActivate: (Connection) -> Unit,
    private val onMenu: (View, Connection) -> Unit,
    private val onFocused: (Long) -> Unit,
) : ListAdapter<Connection, ConnectionListAdapter.Holder>(DIFF) {

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).id

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_connection, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val avatar: TextView = view.findViewById(R.id.item_avatar)
        private val name: TextView = view.findViewById(R.id.item_name)
        private val address: TextView = view.findViewById(R.id.item_address)
        private val lastUsed: TextView = view.findViewById(R.id.item_last_used)
        private val chipSsh: TextView = view.findViewById(R.id.item_chip_ssh)
        private val chipViewOnly: TextView = view.findViewById(R.id.item_chip_view_only)
        private val chipQuality: TextView = view.findViewById(R.id.item_chip_quality)
        private val more: MaterialButton = view.findViewById(R.id.item_more)

        fun bind(connection: Connection) {
            val context = itemView.context
            val tint = ConnectionLook.tint(context, connection.id)
            avatar.text = ConnectionLook.initial(connection)
            avatar.backgroundTintList = ColorStateList.valueOf(tint.container)
            avatar.setTextColor(tint.content)
            name.text = connection.name
            address.text = ConnectionLook.address(context, connection)
            chipSsh.isVisible = connection.sshEnabled
            chipViewOnly.isVisible = connection.viewOnly
            chipQuality.isVisible = !connection.autoSelect
            chipQuality.text = context.getString(R.string.tile_chip_quality, connection.qualityLevel)
            val now = System.currentTimeMillis()
            lastUsed.text = if (connection.lastUsed <= 0L) {
                context.getString(R.string.tile_never_used)
            } else if (now - connection.lastUsed < DateUtils.MINUTE_IN_MILLIS) {
                // At minute resolution the platform would say "0 min. ago".
                context.getString(R.string.tile_used_just_now)
            } else {
                val relative = DateUtils.getRelativeTimeSpanString(
                    connection.lastUsed,
                    now,
                    DateUtils.MINUTE_IN_MILLIS,
                    DateUtils.FORMAT_ABBREV_RELATIVE,
                )
                context.getString(R.string.tile_last_used, relative)
            }
            more.contentDescription = context.getString(R.string.tile_more, connection.name)
            more.tooltipText = more.contentDescription
            more.setOnClickListener { onMenu(it, connection) }
            itemView.contentDescription = "${connection.name}, ${address.text}, ${lastUsed.text}"
            itemView.setOnClickListener { onActivate(connection) }
            itemView.setOnContextClickListener { tile ->
                onMenu(tile, connection)
                true
            }
            itemView.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) onFocused(connection.id)
            }
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<Connection>() {
            override fun areItemsTheSame(oldItem: Connection, newItem: Connection): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: Connection, newItem: Connection): Boolean =
                oldItem == newItem
        }
    }
}
