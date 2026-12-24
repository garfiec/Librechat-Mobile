package com.garfiec.librechat.shared.navigation

import com.garfiec.librechat.core.common.di.KoinQualifiers
import kotlinx.serialization.modules.SerializersModule
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

val sharedAppModule = module {
    viewModelOf(::NavHostViewModel)
    viewModel { ServerCertificateBannerViewModel(get(), get(), get(), get(), get(), get(KoinQualifiers.IO)) }
    single { DeepLinkInbox() }
    single<SerializersModule>(named("navigation")) { navigationSerializersModule }
}
