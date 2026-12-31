package cn.siwu.reader

import org.junit.Test
import java.io.File
import java.util.zip.*

class ZipTest {
    @Test fun acceptsContainerRejectsBrokenArchive() {
        val tmp=File.createTempFile("cjk",".epub")
        try {
            ZipOutputStream(tmp.outputStream()).use { out ->
                for(name in listOf("META-INF/container.xml","a.xhtml")) {
                    out.putNextEntry(ZipEntry(name))
                    out.write("小説".toByteArray())
                    out.closeEntry()
                }
            }
            verifyEpub(tmp)
            tmp.writeBytes(tmp.readBytes().take(20).toByteArray())
            check(runCatching { verifyEpub(tmp) }.isFailure)
        } finally { tmp.delete() }
    }
}
