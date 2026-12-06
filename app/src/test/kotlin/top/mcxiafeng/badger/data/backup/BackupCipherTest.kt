package top.mcxiafeng.badger.data.backup

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupCipherTest {
    @Test
    fun roundTripKeepsPlaintextOutOfBlob() {
        val plain = "api_key=sk-secret".toByteArray()

        val blob = BackupCipher.encrypt(plain, "exportArchive")

        assertThat(blob).isNotEqualTo(plain)
        assertThat(BackupCipher.decrypt(blob, "exportArchive")).isEqualTo(plain)
    }

    @Test
    fun samePasswordDifferentSaltsProduceDifferentBlobs() {
        val plain = "same".toByteArray()

        val first = BackupCipher.encrypt(plain, "pw")
        val second = BackupCipher.encrypt(plain, "pw")

        assertThat(first).isNotEqualTo(second)
        assertThat(BackupCipher.decrypt(first, "pw")).isEqualTo(plain)
        assertThat(BackupCipher.decrypt(second, "pw")).isEqualTo(plain)
    }

    @Test
    fun wrongPasswordFailsAuthentication() {
        val blob = BackupCipher.encrypt("secret".toByteArray(), "right")

        assertThrows(Exception::class.java) { BackupCipher.decrypt(blob, "wrong") }
    }

    @Test
    fun truncatedBlobIsRejected() {
        val blob = BackupCipher.encrypt("secret".toByteArray(), "pw")

        assertThrows(IllegalArgumentException::class.java) {
            BackupCipher.decrypt(blob.copyOf(10), "pw")
        }
    }
}
