package com.nixsys.mcpeinstaller.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.nixsys.mcpeinstaller.databinding.ItemVariantCardBinding

class VariantAdapter(
    private val variants: List<Int>,
    private var selectedPosition: Int,
    private val onVariantSelected: (Int) -> Unit
) : RecyclerView.Adapter<VariantAdapter.VariantViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VariantViewHolder {
        val binding = ItemVariantCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VariantViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VariantViewHolder, position: Int) {
        holder.bind(variants[position], position == selectedPosition)
    }

    override fun getItemCount() = variants.size

    inner class VariantViewHolder(private val binding: ItemVariantCardBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(variantNum: Int, isSelected: Boolean) {
            binding.tvVariantTitle.text = VariantPresentation.cleanTitle(variantNum)
            binding.tvVariantDesc.text = VariantPresentation.cleanDescription(variantNum)
            binding.rbVariant.isChecked = isSelected

            // Cambiar el borde si está seleccionado
            if (isSelected) {
                binding.cardVariant.strokeColor = binding.root.context.getColor(com.nixsys.mcpeinstaller.R.color.mcpe_primary)
                binding.cardVariant.strokeWidth = 4
            } else {
                binding.cardVariant.strokeColor = binding.root.context.getColor(com.nixsys.mcpeinstaller.R.color.mcpe_stroke)
                binding.cardVariant.strokeWidth = 2
            }

            binding.cardVariant.setOnClickListener {
                // Usamos absoluteAdapterPosition para evitar el error de compilación
                val currentPos = absoluteAdapterPosition
                if (currentPos != RecyclerView.NO_POSITION) {
                    val previous = selectedPosition
                    selectedPosition = currentPos
                    notifyItemChanged(previous)
                    notifyItemChanged(selectedPosition)
                    onVariantSelected(variants[currentPos])
                }
            }
        }
    }
}
