package com.nixsys.mcpeinstaller.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.nixsys.mcpeinstaller.data.AppLog
import com.nixsys.mcpeinstaller.databinding.ActivityLogsBinding

class LogsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLogsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityLogsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.logsRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.toolbarLogs.setNavigationOnClickListener { finish() }
        binding.btnCopyLogs.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("MCPE Installer logs", binding.tvLogsContent.text))
            Toast.makeText(this, "Registros copiados", Toast.LENGTH_SHORT).show()
        }
        binding.btnClearLogs.setOnClickListener {
            AppLog.clear(this)
            render()
        }
        render()
    }

    private fun render() {
        binding.tvLogsContent.text = AppLog.read(this)
    }
}
