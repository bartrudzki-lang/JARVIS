
package org.stypox.dicio.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.shreyaspatil.permissionflow.compose.rememberPermissionFlowRequestLauncher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Permission
import org.dicio.skill.skill.SkillInfo
import org.stypox.dicio.R
import org.stypox.dicio.di.SkillContextImpl
import org.stypox.dicio.io.input.InputEvent
import org.stypox.dicio.io.input.SttState
import org.stypox.dicio.io.wake.WakeState
import org.stypox.dicio.ui.nav.SearchTopAppBar
import org.stypox.dicio.ui.theme.AppTheme
import org.stypox.dicio.ui.util.InteractionLogPreviews
import org.stypox.dicio.ui.util.SkillInfoPreviews
import org.stypox.dicio.ui.util.SttStatesPreviews
import org.stypox.dicio.util.checkPermissions
import org.stypox.dicio.util.getNonGrantedSecurePermissions
import kotlin.math.abs

@Composable
fun HomeScreen(
    navigationIcon: @Composable () -> Unit,
) {

    val channel = remember {
        Channel<Boolean>()
    }

    val coroutineScope =
        rememberCoroutineScope()

    val launcher =
        rememberPermissionFlowRequestLauncher {
            isGranted ->

            coroutineScope.launch {

                channel.send(
                    isGranted.values.all { it }
                )
            }
        }

    val context = LocalContext.current

    suspend fun requestPermissions(
        permissions: List<Permission>
    ): Boolean {

        val nonGrantedSecurePermissions =
            getNonGrantedSecurePermissions(

                context,

                permissions.filterIsInstance<
                    Permission.SecurePermission
                    >()
            )

        if (
            nonGrantedSecurePermissions
                .isNotEmpty()
        ) {

            return false
        }

        val normalPermissions = permissions

            .filterIsInstance<
                Permission.NormalPermission
                >()

            .map { it.id }

            .toTypedArray()

        if (
            checkPermissions(
                context,
                *normalPermissions
            )
        ) {

            return true
        }

        launcher.launch(normalPermissions)

        return channel.receive()
    }

    val viewModel: HomeScreenViewModel =
        hiltViewModel()

    viewModel.skillEvaluator.permissionRequester =
        ::requestPermissions

    val enabledSkillsInfo =
        viewModel.skillHandler
            .enabledSkillsInfo
            .collectAsState()

    val interactionsState =
        viewModel.skillEvaluator
            .state
            .collectAsState()

    val sttState =
        viewModel.sttInputDevice
            .uiState
            .collectAsState()

    val wakeState =
        viewModel.wakeDevice
            .state
            .collectAsState()

    HomeScreen(

        skillContext =
            viewModel.skillContext,

        skills =
            enabledSkillsInfo.value,

        interactionLog =
            interactionsState.value,

        sttState =
            sttState.value,

        onSttClick = {

            viewModel.sttInputDevice.onClick(
                viewModel.skillEvaluator
                    ::processInputEvent
            )
        },

        wakeState =
            wakeState.value,

        onWakeDownload = {

            viewModel.wakeDevice.download()
        },

        onWakeDisable =
            viewModel::disableWakeWord,

        onManualUserInput = {

            viewModel.skillEvaluator
                .processInputEvent(

                    InputEvent.Final(
                        listOf(
                            Pair(it, 1.0f)
                        )
                    )
                )
        },

        navigationIcon =
            navigationIcon,

        snackbarHost = {

            SnackbarHost(
                hostState =
                    viewModel.snackbarHostState
            )
        }
    )
}

@Composable
fun HomeScreen(
    skillContext: SkillContext,
    skills: List<SkillInfo>?,
    interactionLog: InteractionLog,
    sttState: SttState?,
    onSttClick: () -> Unit,
    wakeState: WakeState?,
    onWakeDownload: () -> Unit,
    onWakeDisable: () -> Unit,
    onManualUserInput: (String) -> Unit,
    navigationIcon: @Composable () -> Unit,
    snackbarHost: @Composable () -> Unit,
) {

    var searchString by rememberSaveable {

        mutableStateOf<String?>(null)
    }

    var systemPanelExpanded by remember {

        mutableStateOf(false)
    }

    val spatialColorScheme =
        JarvisColorScheme.copy(

            secondaryContainer =
                JarvisColorScheme
                    .secondaryContainer
                    .copy(alpha = 0.83f),

            tertiaryContainer =
                JarvisColorScheme
                    .tertiaryContainer
                    .copy(alpha = 0.88f)
        )

    MaterialTheme(
        colorScheme = spatialColorScheme
    ) {

        Scaffold(

            containerColor =
                JarvisColorScheme.background,

            topBar = {

                Column {

                    SearchTopAppBar(

                        searchString =
                            searchString,

                        setSearchString = {

                            searchString = it
                        },

                        onSearch =
                            onManualUserInput,

                        hint = stringResource(
                            R.string.text_input_hint
                        ),

                        title = {

                            Text(
                                text = stringResource(
                                    R.string.app_name
                                )
                            )
                        },

                        searchIcon = {

                            Icon(

                                imageVector =
                                    Icons.Default
                                        .QuestionAnswer,

                                contentDescription =
                                    stringResource(
                                        R.string
                                            .text_input_hint
                                    )
                            )
                        },

                        navigationIcon =
                            navigationIcon
                    )

                    Surface(

                        color =
                            JarvisColorScheme
                                .background,

                        modifier =
                            Modifier.fillMaxWidth()
                    ) {

                        Row(

                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = 8.dp
                                    ),

                            horizontalArrangement =
                                Arrangement.End
                        ) {

                            Box {

                                TextButton(

                                    onClick = {

                                        systemPanelExpanded =
                                            !systemPanelExpanded
                                    }
                                ) {

                                    Text(

                                        text =
                                            "PARAMETRY SYSTEMOWE",

                                        style =
                                            MaterialTheme
                                                .typography
                                                .labelMedium,

                                        color =
                                            MaterialTheme
                                                .colorScheme
                                                .primary
                                    )

                                    Icon(

                                        imageVector =
                                            if (
                                                systemPanelExpanded
                                            ) {

                                                Icons.Default
                                                    .KeyboardArrowUp

                                            } else {

                                                Icons.Default
                                                    .KeyboardArrowDown
                                            },

                                        contentDescription =
                                            if (
                                                systemPanelExpanded
                                            ) {

                                                "Zwiń panel"

                                            } else {

                                                "Rozwiń panel"
                                            },

                                        tint =
                                            MaterialTheme
                                                .colorScheme
                                                .primary
                                    )
                                }

                                DropdownMenu(

                                    expanded =
                                        systemPanelExpanded,

                                    onDismissRequest = {

                                        systemPanelExpanded =
                                            false
                                    },

                                    modifier =
                                        Modifier.widthIn(
                                            min = 260.dp,
                                            max = 340.dp
                                        )
                                ) {

                                    JarvisHud(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            },

            content = { paddingValues ->

                Box(

                    modifier =
                        Modifier
                            .padding(paddingValues)
                            .fillMaxSize()
                ) {

                    // Warstwa przestrzenna
                    // renderowana przez GPU.

                    JarvisReactorBackground(

                        modifier =
                            Modifier.fillMaxSize()
                    )

                    // Niezależna warstwa rozmowy.
                    // Tekst pozostaje przed reaktorem.

                    Column(

                        modifier =
                            Modifier.fillMaxSize()
                    ) {

                        InteractionList(

                            skillContext =
                                skillContext,

                            skills =
                                skills,

                            interactionLog =
                                interactionLog,

                            onConfirmedQuestionClick = {

                                searchString = it
                            },

                            wakeState =
                                wakeState,

                            onWakeDownload =
                                onWakeDownload,

                            onWakeDisable =
                                onWakeDisable,

                            modifier =
                                Modifier.weight(1f)
                        )
                    }
                }
            },

            bottomBar = {

                if (sttState != null) {

                    Surface(

                        modifier =
                            Modifier.fillMaxWidth(),

                        color =
                            JarvisColorScheme
                                .background
                    ) {

                        Box(

                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(
                                        vertical = 8.dp
                                    ),

                            contentAlignment =
                                Alignment.Center
                        ) {

                            SttFab(

                                state =
                                    sttState,

                                onClick =
                                    onSttClick
                            )
                        }
                    }
                }
            },

            snackbarHost =
                snackbarHost
        )
    }
}

@Composable
private fun JarvisReactorBackground(
    modifier: Modifier = Modifier
) {

    // Nie uruchamiamy OpenGL
    // w podglądzie Android Studio.

    if (LocalInspectionMode.current) {

        Box(modifier = modifier)

        return
    }

    val context =
        LocalContext.current

    val reactor = remember(context) {

        JarvisReactor3D(context)
    }

    LifecycleResumeEffect(reactor) {

        reactor.onResume()

        onPauseOrDispose {

            reactor.onPause()
        }
    }

    AndroidView(

        factory = {

            reactor
        },

        modifier = modifier
    )
}

@Preview
@Composable
private fun HomeScreenPreview(
    @PreviewParameter(
        InteractionLogPreviews::class
    ) interactionLog: InteractionLog
) {

    val sttStatesPreviews = remember {

        SttStatesPreviews()
            .values
            .toList()
    }

    var i by remember {

        mutableIntStateOf(
            abs(interactionLog.hashCode())
        )
    }

    AppTheme {

        HomeScreen(

            skillContext =
                SkillContextImpl.newForPreviews(
                    LocalContext.current
                ),

            skills =
                SkillInfoPreviews()
                    .values
                    .toList(),

            interactionLog =
                interactionLog,

            sttState =
                sttStatesPreviews[
                    i % sttStatesPreviews.size
                ],

            onSttClick = {

                i += 1
            },

            wakeState = null,

            onWakeDownload = {},

            onWakeDisable = {},

            onManualUserInput = {},

            navigationIcon = {

                IconButton(
                    onClick = {}
                ) {

                    Icon(

                        imageVector =
                            Icons.Default.Menu,

                        contentDescription =
                            null
                    )
                }
            },

            snackbarHost = {}
        )
    }
}
