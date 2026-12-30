package com.cassiadev.sandboxhost

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cassiadev.sandboxhost.capability.CapabilityDispatcher
import com.cassiadev.sandboxhost.capability.IsolatedStorage
import com.cassiadev.sandboxhost.capability.MediaStoreSaver
import com.cassiadev.sandboxhost.platform.AndroidMediaStoreImageStore
import com.cassiadev.sandboxhost.platform.SharedPreferencesKeyValueStore
import com.cassiadev.sandboxhost.presentation.HostViewModel
import com.cassiadev.sandboxhost.registry.BuiltInMiniAppRegistry
import com.cassiadev.sandboxhost.ui.HostScreen
import com.cassiadev.sandboxhost.ui.theme.SandboxHostTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContext = applicationContext
        val viewModelFactory = HostViewModelFactory(appContext)

        setContent {
            SandboxHostTheme {
                val hostViewModel: HostViewModel = viewModel(factory = viewModelFactory)
                HostScreen(viewModel = hostViewModel)
            }
        }
    }
}

private class HostViewModelFactory(
    private val appContext: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(HostViewModel::class.java)) {
            val prefs = appContext.getSharedPreferences(
                "sandboxhost_isolated_storage",
                Context.MODE_PRIVATE,
            )
            val isolatedStorage = IsolatedStorage(SharedPreferencesKeyValueStore(prefs))
            val mediaStoreSaver = MediaStoreSaver(
                pendingImageStore = AndroidMediaStoreImageStore(appContext.contentResolver),
            )
            val capabilityDispatcher = CapabilityDispatcher(
                isolatedStorage = isolatedStorage,
                mediaStoreSaver = mediaStoreSaver,
            )
            return HostViewModel(
                registry = BuiltInMiniAppRegistry(),
                capabilityDispatcher = capabilityDispatcher,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
