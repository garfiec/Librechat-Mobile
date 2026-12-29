package com.garfiec.librechat.feature.auth.di

import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.feature.auth.diagnostics.DiagnosticLogExportViewModel
import com.garfiec.librechat.feature.auth.viewmodel.ForgotPasswordViewModel
import com.garfiec.librechat.feature.auth.viewmodel.LoginViewModel
import com.garfiec.librechat.feature.auth.viewmodel.RegisterViewModel
import com.garfiec.librechat.feature.auth.viewmodel.ResetPasswordViewModel
import com.garfiec.librechat.feature.auth.viewmodel.ServerUrlViewModel
import com.garfiec.librechat.feature.auth.viewmodel.SsoLoginViewModel
import com.garfiec.librechat.feature.auth.viewmodel.TermsViewModel
import com.garfiec.librechat.feature.auth.viewmodel.TwoFactorSetupViewModel
import com.garfiec.librechat.feature.auth.viewmodel.TwoFactorViewModel
import com.garfiec.librechat.feature.auth.viewmodel.VerifyEmailViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// No authPlatformModule: this module's platform seams (the `SsoWebView` composable,
// `platformBlocksCleartextToDomainNames`) are expect/actuals the compiler links. An unimplemented
// expect is a compile error, so they need no DI binding and no runtime check.
val authModule = module {
    // Lambda form (not viewModelOf) for the addAccount mode flag and account id the add-account nav entry
    // passes via parametersOf — see the note below.
    viewModel { params ->
        ServerUrlViewModel(
            serverDataStore = get(),
            serverRepository = get(),
            configRepository = get(),
            accountSwitcher = get(),
            accountRoster = get(),
            savedStateHandle = get(),
            addAccount = params.getOrNull<Boolean>() ?: false,
            reauthAccountId = params.getOrNull<String>(),
            gateAccess = get(),
            certificateTrust = get(),
            trustStore = get(),
            clientCertStore = get(),
            ioDispatcher = get(KoinQualifiers.IO),
        )
    }
    viewModelOf(::LoginViewModel)
    viewModelOf(::RegisterViewModel)
    viewModelOf(::SsoLoginViewModel)
    // Koin's constructor-DSL (`viewModelOf`) wires every argument via `get()` and cannot read
    // values passed through `parametersOf`. The VMs below receive initial seeds (email, user
    // id, token, temp token) from the navigation layer via `parametersOf`, so the lambda-form
    // `viewModel { params -> ... }` is the only DSL that works here.
    viewModel { params ->
        VerifyEmailViewModel(
            userRepository = get(),
            accountSwitcher = get(),
            initialEmail = params.getOrNull<String>(),
            sendNow = params.getOrNull<Boolean>() ?: false,
        )
    }
    viewModelOf(::ForgotPasswordViewModel)
    viewModel { params ->
        ResetPasswordViewModel(
            authRepository = get(),
            configRepository = get(),
            accountSwitcher = get(),
            serverDataStore = get(),
            bannerRepository = get(),
            initialUserId = params.getOrNull(),
            initialToken = params.getOrNull(),
        )
    }
    viewModel { params ->
        TwoFactorViewModel(
            authRepository = get(),
            configRepository = get(),
            accountSwitcher = get(),
            serverDataStore = get(),
            initialTempToken = params.getOrNull(),
        )
    }
    viewModel { params ->
        TwoFactorSetupViewModel(
            authRepository = get(),
            configRepository = get(),
            tempToken = params.get(),
        )
    }
    viewModelOf(::TermsViewModel)
    viewModelOf(::DiagnosticLogExportViewModel)
}
