package com.pi.server

import java.io.File

object Config {
    val openAiApiKey: String? = System.getenv("OPENAI_API_KEY")?.takeIf { it.isNotBlank() }
    val googleMapsApiKey: String? = System.getenv("GOOGLE_MAPS_API_KEY")?.takeIf { it.isNotBlank() }

    /** 專案根目錄下的 static（與 Python 版相同） */
    val staticDir: File = run {
        val env = System.getenv("STATIC_DIR")
        if (!env.isNullOrBlank()) File(env)
        else {
            val cwd = File(System.getProperty("user.dir", "."))
            val a = File(cwd, "static")
            val b = File(cwd.parentFile, "static")
            when {
                a.isDirectory -> a
                b.isDirectory -> b
                else -> File(cwd, "static")
            }
        }
    }
}
