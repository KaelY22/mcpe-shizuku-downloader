package com.nixsys.mcpetool.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.nixsys.mcpetool.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvStatus.text = "Base lista — próximo paso: parser + Shizuku + descarga"
    }
}
