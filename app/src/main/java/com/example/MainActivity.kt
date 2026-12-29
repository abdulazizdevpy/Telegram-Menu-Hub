package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.AppPreferences
import com.example.data.BotRepository
import com.example.data.PreferencesRepository
import com.example.media.TelegramMediaService
import com.example.ui.MenuHubViewModel
import com.example.ui.appStrings
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOutWithCleanup
import com.example.ui.screens.MenuHubScreen
import com.example.ui.theme.TelegramMenuHubTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TelegramMenuHubApp(
                onThemeChanged = { dark ->
                    enableEdgeToEdge(
                        statusBarStyle = if (dark) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        },
                        navigationBarStyle = if (dark) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        }
                    )
                }
            )
        }
    }
}

@Composable
private fun TelegramMenuHubApp(
    onThemeChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefsRepo = remember(context) { PreferencesRepository(context.applicationContext) }
    val prefs by prefsRepo.preferencesFlow.collectAsStateWithLifecycle(initialValue = AppPreferences())
    val credentialManager = remember(context) { CredentialManager.create(context) }

    LaunchedEffect(prefs.darkTheme) {
        onThemeChanged(prefs.darkTheme)
    }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val layoutDirection = if (prefs.arabicLocale) LayoutDirection.Rtl else LayoutDirection.Ltr
    val strings = remember(prefs.arabicLocale) { appStrings(prefs.arabicLocale) }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        TelegramMenuHubTheme(darkTheme = prefs.darkTheme) {
            val user = currentUser
            if (user == null) {
                AuthScreen(
                    strings = strings,
                    darkTheme = prefs.darkTheme,
                    onToggleDarkTheme = {
                        scope.launch { prefsRepo.setDarkTheme(!prefs.darkTheme) }
                    },
                    onToggleLanguage = {
                        scope.launch { prefsRepo.setArabicLocale(!prefs.arabicLocale) }
                    },
                    onAuthSuccess = {
                        currentUser = Firebase.auth.currentUser
                    }
                )
            } else {
                val uid = user.uid
                key(uid) {
                    val hubViewModel: MenuHubViewModel = viewModel(
                        key = uid,
                        factory = viewModelFactory {
                            initializer {
                                val app = checkNotNull(this[APPLICATION_KEY]) {
                                    "APPLICATION_KEY missing from CreationExtras"
                                }
                                // CRITICAL: Always initialize Firestore with R.string.firestore_database_id
                                val databaseId = app.getString(R.string.firestore_database_id)
                                val firestore = FirebaseFirestore.getInstance(databaseId)
                                MenuHubViewModel(
                                    repository = BotRepository(firestore),
                                    mediaService = TelegramMediaService(),
                                    preferencesRepository = PreferencesRepository(app),
                                    currentUserId = uid,
                                    currentUserEmail = user.email,
                                    currentUserDisplayName = user.displayName
                                )
                            }
                        }
                    )

                    MenuHubScreen(
                        viewModel = hubViewModel,
                        strings = strings,
                        onSignOut = {
                            signOutWithCleanup(
                                credentialManager = credentialManager,
                                scope = scope,
                                onSignOutComplete = {
                                    currentUser = null
                                }
                            )
                        }
                    )
                }
            }
        }
    }
}
