package com.garfiec.librechat.feature.auth.di

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SsoRiskDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BannerRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ServerRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.logging.DiagnosticLogRepository
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Test
import org.koin.test.verify.verify

class AuthModuleVerificationTest {
    @Test
    fun verifyAuthModule() {
        authModule.verify(
            extraTypes = listOf(
                Context::class,
                Application::class,
                ServerDataStore::class,
                ServerRepository::class,
                AuthRepository::class,
                BannerRepository::class,
                ConfigRepository::class,
                CertificateTrustRegistry::class,
                UserRepository::class,
                SsoRiskDataStore::class,
                AccountSwitcher::class,
                AccountRoster::class,
                DiagnosticLogRepository::class,
                // Supplied by a ViewModel's CreationExtras at resolution time, never declared.
                SavedStateHandle::class,
                // ServerUrlViewModel's addAccount mode flag, injected via parametersOf.
                Boolean::class,
                // Core/common injects these via qualifiers.
                CoroutineDispatcher::class,
            ),
        )
    }
}
