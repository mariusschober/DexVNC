package io.github.mariusschober.dexvnc.ui.launcher

import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.data.HostPort

/**
 * One row per saved connection. Stable ids keep focus on the same row across refreshes.
 * [onActivate] is a click or Enter, [onMenu] a right-click, [onFocused] reports the focused row.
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
        private val name: TextView = view.findViewById(R.id.item_name)
        private val address: TextView = view.findViewById(R.id.item_address)
        private val lastUsed: TextView = view.findViewById(R.id.item_last_used)
        private val viewOnlyBadge: TextView = view.findViewById(R.id.item_badge_view_only)
        private val qualityBadge: TextView = view.findViewById(R.id.item_badge_quality)

        fun bind(connection: Connection) {
            val context = itemView.context
            name.text = connection.name
            // Through SSH the row shows the login and the SSH server, which is where the connection really goes.
            address.text = if (connection.sshEnabled) {
                "${connection.sshUser}@${connection.sshHost}"
            } else {
                HostPort.format(connection.host, connection.port)
            }
            viewOnlyBadge.isVisible = connection.viewOnly
            qualityBadge.isVisible = !connection.autoSelect
            qualityBadge.text = context.getString(R.string.launcher_badge_quality, connection.qualityLevel)
            lastUsed.text = if (connection.lastUsed <= 0L) {
                context.getString(R.string.launcher_never_used)
            } else {
                val relative = DateUtils.getRelativeTimeSpanString(
                    connection.lastUsed,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                    DateUtils.FORMAT_ABBREV_RELATIVE,
                )
                context.getString(R.string.launcher_last_used, relative)
            }
            itemView.setOnClickListener { onActivate(connection) }
            itemView.setOnContextClickListener { row ->
                onMenu(row, connection)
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
