package cn.siwu.reader

import android.app.Application
import androidx.work.Configuration

/** Allow WorkManager to initialize on first use (including an OS job wakeup). */
class ReaderApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration by lazy { Configuration.Builder().build() }
}
