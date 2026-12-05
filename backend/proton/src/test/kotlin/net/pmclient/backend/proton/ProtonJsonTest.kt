package net.pmclient.backend.proton

import assertk.assertThat
import assertk.assertions.containsExactly
import org.junit.Test

class ProtonJsonTest {
    @Test
    fun parsesFolders() {
        val json = """
            [{"id":"0","name":"Inbox","kind":"system","parentId":""},
             {"id":"w1","name":"Work","kind":"folder","parentId":""},
             {"id":"c1","name":"2026","kind":"folder","parentId":"w1"},
             {"id":"r1","name":"Receipts","kind":"label","parentId":""}]
        """.trimIndent()

        assertThat(ProtonJson.folders(json)).containsExactly(
            ProtonFolder("0", "Inbox", ProtonFolderKind.SYSTEM, null),
            ProtonFolder("w1", "Work", ProtonFolderKind.FOLDER, null),
            ProtonFolder("c1", "2026", ProtonFolderKind.FOLDER, "w1"),
            ProtonFolder("r1", "Receipts", ProtonFolderKind.LABEL, null),
        )
    }

    @Test
    fun parsesMessages() {
        val json = """
            [{"id":"m1","time":1764835200,"unread":true,"starred":false,"replied":true},
             {"id":"m2","time":1764831600,"unread":false,"starred":true,"replied":false}]
        """.trimIndent()

        assertThat(ProtonJson.messages(json)).containsExactly(
            ProtonMessageMeta("m1", 1764835200, unread = true, starred = false, replied = true),
            ProtonMessageMeta("m2", 1764831600, unread = false, starred = true, replied = false),
        )
    }
}
