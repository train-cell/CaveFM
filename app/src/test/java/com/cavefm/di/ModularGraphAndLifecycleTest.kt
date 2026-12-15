package com.cavefm.di

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.cavefm.core.AesGcmSecretCipher
import com.cavefm.core.SecureStorage
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.ui.viewmodel.StudioViewModel
import com.cavefm.ui.viewmodel.SystemViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ModularGraphAndLifecycleTest {
    private fun testContainer(ctx: Application): AppContainer =
        AppContainer(ctx, SecureStorage(AesGcmSecretCipher(ByteArray(32) { 7 }), FakeKeyValueStore()))

    @Test
    fun subGraphsShareSingleStorageAiAndRadioInstancesAndRefreshAtomically() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val container = testContainer(ctx)

        assertSame(container.storage.db, container.db)
        assertSame(container.storage.settingsRepo, container.settingsRepo)
        assertSame(container.ai.router, container.router)
        assertSame(container.radio.director, container.director)
        assertSame(container.radio.player, container.player)

        val beforeRouter = container.router
        container.secureStorage.addGeminiApiKey("AIzaTestKeyForGraphRefresh0001")
        container.refreshKeys()
        assertNotSame(beforeRouter, container.router)
        assertSame(container.ai.router, container.router)
        assertTrue(container.secureStorage.geminiApiKeys().isNotEmpty())
        container.close()
    }

    @Test
    fun featureViewModelsSurviveProviderLookupAndRetainDraftState() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val container = testContainer(ctx)
        val store = ViewModelStore()

        val systemVm1 = ViewModelProvider(store, SystemViewModel.factory(container))[SystemViewModel::class.java]
        systemVm1.updateDraft { it.copy(city = "Thessaloniki") }
        val systemVm2 = ViewModelProvider(store, SystemViewModel.factory(container))[SystemViewModel::class.java]
        assertSame(systemVm1, systemVm2)
        assertEquals("Thessaloniki", systemVm2.draft.value.city)
        assertEquals("Athens", container.settingsRepo.settings.value.city)

        val studioVm1 = ViewModelProvider(store, StudioViewModel.factory(container))[StudioViewModel::class.java]
        val studioVm2 = ViewModelProvider(store, StudioViewModel.factory(container))[StudioViewModel::class.java]
        assertSame(studioVm1, studioVm2)

        store.clear()
        container.close()
    }
}
