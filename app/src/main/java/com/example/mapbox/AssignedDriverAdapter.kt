package com.example.mapbox

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class AssignedDriverAdapter(
    private val items: MutableList<Pair<String, String>>,
    private val onRemove: (String) -> Unit
) : RecyclerView.Adapter<AssignedDriverAdapter.ViewHolder>() {

    inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) {
        val tvName: TextView = v.findViewById(R.id.tv_assigned_name)
        val btnRemove: ImageButton = v.findViewById(R.id.btn_remove_assigned)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_assigned_driver, parent, false)
        return ViewHolder(v)
    }

    override fun onBindViewHolder(holder: ViewHolder, pos: Int) {
        val (uid, name) = items[pos]
        holder.tvName.text = name
        holder.btnRemove.setOnClickListener { onRemove(uid) }
    }

    override fun getItemCount() = items.size

    // Método para actualizar la lista externamente
    fun updateItems(newItems: List<Pair<String, String>>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }
}