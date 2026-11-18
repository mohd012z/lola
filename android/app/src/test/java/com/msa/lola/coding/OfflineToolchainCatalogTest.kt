package com.msa.lola.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineToolchainCatalogTest {
    @Test fun catalogIdsAreUniqueAndAllSourcesAreHttps() {
        val items = OfflineToolchainCatalog.libraries
        assertEquals(items.size, items.map { it.id }.distinct().size)
        assertTrue(items.all { it.projectUrl.startsWith("https://") })
        assertTrue(items.all { it.licenseReview.isNotBlank() })
    }

    @Test fun apkToolchainIsRepresentedWithoutClaimingItIsInstalled() {
        assertNotNull(OfflineToolchainCatalog.byId("aapt2"))
        assertNotNull(OfflineToolchainCatalog.byId("r8-d8"))
        assertNotNull(OfflineToolchainCatalog.byId("apksig"))
        assertTrue(OfflineToolchainCatalog.byCapability(CodingCapability.PACKAGE_APK).size >= 3)
    }

    @Test fun unknownLibraryIsNotPretendedToExist() {
        assertEquals(null, OfflineToolchainCatalog.byId("not-installed"))
        assertFalse(OfflineToolchainCatalog.libraries.isEmpty())
    }
}
