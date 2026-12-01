package top.mcxiafeng.badger.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.network.ShortIoDomain
import top.mcxiafeng.badger.network.ShortIoLink
import top.mcxiafeng.badger.network.ShortLinkService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ShortLinkDomainSelectionTest {
    @Test
    fun switchingDomainsInvalidatesOnlyTheOldLinkSelection() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val oldDomain = ShortIoDomain(1, "old.example.test")
        val oldLink = ShortIoLink("old-id", "old-path", "https://old.example.test/old-path", "https://example.test/card")
        ShortLinkService.saveDomainSelection(context, oldDomain)
        ShortLinkService.saveLinkSelection(context, oldLink)
        ShortLinkService.saveDomainSelection(context, oldDomain)
        assertThat(ShortLinkService.getLinkId(context)).isEqualTo(oldLink.idString)
        assertThat(ShortLinkService.getShortUrl(context)).isEqualTo(oldLink.shortURL)

        ShortLinkService.saveDomainSelection(context, ShortIoDomain(2, "new.example.test"))
        assertThat(ShortLinkService.getDomain(context)).isEqualTo("new.example.test")
        assertThat(ShortLinkService.getLinkId(context)).isEmpty()
        assertThat(ShortLinkService.getShortUrl(context)).isNull()
    }
}
