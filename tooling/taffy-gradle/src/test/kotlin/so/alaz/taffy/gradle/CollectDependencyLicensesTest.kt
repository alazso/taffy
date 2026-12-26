package so.alaz.taffy.gradle

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CollectDependencyLicensesTest {

    private fun isLicense(path: String) = CollectDependencyLicenses.isLicense(path.split('/'))

    @Test
    fun aFileDirectlyInMetaInfIsALicenseFileWhenItsNameStartsWithLicenseOrNotice() {
        assertThat(
            listOf(
                "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/license-apache", "META-INF/LICENSES",
                "META-INF/NOTICE", "META-INF/notice.md", "META-INF/NOTICES.txt", "meta-inf/Notice",
            ),
        ).allMatch(::isLicense)
        assertThat(listOf("META-INF/MANIFEST.MF", "META-INF/licenses/x/LICENSE", "META-INF/LICENSE/a"))
            .noneMatch(::isLicense)
    }

    @Test
    fun aFileAtTheRootIsALicenseFileOnlyWithALicenseOrNoticeNameAndATextExtension() {
        assertThat(
            listOf(
                "LICENSE", "license", "NOTICE", "notice.txt", "NOTICE.md", "LICENSE.html", "LICENSE.htm",
                "LICENSE-APACHE-2.0.txt", "LICENSE-2.0", "license_mit", "NOTICE-third-party.md",
            ),
        ).allMatch(::isLicense)
        assertThat(
            listOf(
                "LICENSES.txt", "license.properties", "LICENSE.class", "LicenseManager.class", "NOTICEBOARD",
                "LICENSE-x.properties", "LICENSE.APACHE", "license.json", "MyLICENSE", "org/LICENSE",
            ),
        ).noneMatch(::isLicense)
    }
}
