package org.stypox.dicio.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.shreyaspatil.permissionflow.compose.rememberPermissionFlowRequestLauncher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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

        if (nonGrantedSecurePermissions.isNotEmpty()) {
            return false
        }

        val normalPermissions = permissions
            .filterIsInstance<
                Permission.NormalPermission
                >()
            .map { it.id }
            .toTypedArray()

        if (checkPermissions(context, *normalPermissions)) {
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

    val speakingProvider = remember(viewModel) {
        {
            viewModel.speechOutputDevice.isSpeaking
        }
    }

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

            viewModel.skillEvaluator.processInputEvent(
                InputEvent.Final(
                    listOf(Pair(it, 1.0f))
                )
            )
        },

        navigationIcon =
            navigationIcon,

        isSpeaking =
            speakingProvider,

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
    isSpeaking: () -> Boolean = { false },
    snackbarHost: @Composable () -> Unit,
) {

    var searchString by rememberSaveable {
        mutableStateOf<String?>(null)
    }

    var systemPanelExpanded by remember {
        mutableStateOf(false)
    }

    var conversationExpanded by rememberSaveable {
        mutableStateOf(false)
    }

    BackHandler(
        enabled = conversationExpanded
    ) {
        conversationExpanded = false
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
                                    Icons.Default.QuestionAnswer,

                                contentDescription =
                                    stringResource(
                                        R.string.text_input_hint
                                    )
                            )
                        },

                        navigationIcon =
                            navigationIcon
                    )

                    Surface(

                        color =
                            JarvisColorScheme.background,

                        modifier =
                            Modifier.fillMaxWidth()
                    ) {

                        Row(

                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),

                            horizontalArrangement =
                                Arrangement.SpaceBetween,

                            verticalAlignment =
                                Alignment.CenterVertically
                        ) {

                            TextButton(

                                onClick = {

                                    systemPanelExpanded = false

                                    conversationExpanded =
                                        !conversationExpanded
                                }
                            ) {

                                Icon(

                                    imageVector =
                                        Icons.Default.QuestionAnswer,

                                    contentDescription =
                                        "Historia rozmowy",

                                    tint =
                                        MaterialTheme
                                            .colorScheme
                                            .primary
                                )

                                Text(

                                    text =
                                        "ROZMOWA",

                                    modifier =
                                        Modifier.padding(
                                            start = 6.dp
                                        ),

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
                                        if (conversationExpanded) {
                                            Icons.Default.KeyboardArrowUp
                                        } else {
                                            Icons.Default.KeyboardArrowDown
                                        },

                                    contentDescription =
                                        if (conversationExpanded) {
                                            "Zwiń rozmowę"
                                        } else {
                                            "Rozwiń rozmowę"
                                        }
                                )
                            }

                            Box {

                                TextButton(

                                    onClick = {

                                        conversationExpanded = false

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
                                            if (systemPanelExpanded) {
                                                Icons.Default.KeyboardArrowUp
                                            } else {
                                                Icons.Default.KeyboardArrowDown
                                            },

                                        contentDescription =
                                            if (systemPanelExpanded) {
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
                                        systemPanelExpanded = false
                                    },

                                    modifier =
                                        Modifier.widthIn(
                                            min = 260.dp,
                                            max = 340.dp
                                        )
                                ) {

                                    JarvisHud(
                                        modifier =
                                            Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            },

            content = { paddingValues ->

                Box(

                    modifier = Modifier
                        .padding(paddingValues)
                        .fillMaxSize()
                ) {

                    JarvisReactorBackground(

                        modifier =
                            Modifier.fillMaxSize(),

                        isSpeaking =
                            isSpeaking
                    )

                    if (
                        !conversationExpanded &&
                        wakeState != null
                    ) {

                        Column(

                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .zIndex(1f)
                        ) {

                            WakeWordWidget(

                                wakeState =
                                    wakeState,

                                onWakeDownload =
                                    onWakeDownload,

                                onWakeDisable =
                                    onWakeDisable
                            )
                        }
                    }

                    // Panel rozwijany bezposrednio
                    // spod gornego paska aplikacji.

                    AnimatedVisibility(

                        visible =
                            conversationExpanded,

                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .zIndex(2f),

                        enter = expandVertically(

                            expandFrom =
                                Alignment.Top,

                            animationSpec =
                                tween(280),

                            clip = true
                        ),

                        exit = shrinkVertically(

                            shrinkTowards =
                                Alignment.Top,

                            animationSpec =
                                tween(220),

                            clip = true
                        )
                    ) {

                        Surface(

                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(0.82f),

                            color =
                                JarvisColorScheme.background,

                            shape =
                                RoundedCornerShape(
                                    bottomStart = 20.dp,
                                    bottomEnd = 20.dp
                                ),

                            tonalElevation = 4.dp
                        ) {

                            Column(

                                modifier =
                                    Modifier.fillMaxSize()
                            ) {

                                Row(

                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            horizontal = 16.dp,
                                            vertical = 6.dp
                                        ),

                                    horizontalArrangement =
                                        Arrangement.SpaceBetween,

                                    verticalAlignment =
                                        Alignment.CenterVertically
                                ) {

                                    Text(

                                        text =
                                            "HISTORIA ROZMOWY",

                                        style =
                                            MaterialTheme
                                                .typography
                                                .titleSmall,

                                        color =
                                            MaterialTheme
                                                .colorScheme
                                                .primary
                                    )

                                    IconButton(

                                        onClick = {
                                            conversationExpanded = false
                                        }
                                    ) {

                                        Icon(

                                            imageVector =
                                                Icons.Default.KeyboardArrowUp,

                                            contentDescription =
                                                "Zwiń rozmowę",

                                            tint =
                                                MaterialTheme
                                                    .colorScheme
                                                    .primary
                                        )
                                    }
                                }

                                if (
                                    interactionLog.interactions.isEmpty() &&
                                    interactionLog.pendingQuestion == null
                                ) {

                                    Text(

                                        text =
                                            "Brak wiadomości w bieżącej rozmowie.",

                                        modifier =
                                            Modifier.padding(
                                                horizontal = 20.dp,
                                                vertical = 12.dp
                                            ),

                                        style =
                                            MaterialTheme
                                                .typography
                                                .bodyMedium,

                                        color =
                                            MaterialTheme
                                                .colorScheme
                                                .onSurfaceVariant
                                    )
                                }

                                InteractionList(

                                    skillContext =
                                        skillContext,

                                    skills =
                                        skills,

                                    interactionLog =
                                        interactionLog,

                                    onConfirmedQuestionClick = {

                                        conversationExpanded = false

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
                    }
                }
            },

            bottomBar = {

                if (sttState != null) {

                    Surface(

                        modifier =
                            Modifier.fillMaxWidth(),

                        color =
                            JarvisColorScheme.background
                    ) {

                        Box(

                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(vertical = 8.dp),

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
    modifier: Modifier = Modifier,
    isSpeaking: () -> Boolean = { false }
) {

    if (LocalInspectionMode.current) {

        Box(modifier = modifier)

        return
    }

    val context =
        LocalContext.current

    val reactor = remember(context) {

        JarvisReactor3D(context)
    }

    val scope =
        rememberCoroutineScope()

    val speakingProvider by rememberUpdatedState(
        isSpeaking
    )

    LifecycleResumeEffect(reactor) {

        reactor.onResume()

        val speechMonitor = scope.launch {

            var previousState: Boolean? = null

            while (isActive) {

                val speaking =
                    speakingProvider()

                if (speaking != previousState) {

                    reactor.setSpeaking(speaking)

                    previousState = speaking
                }

                delay(50L)
            }
        }

        onPauseOrDispose {

            speechMonitor.cancel()

            reactor.setSpeaking(false)

            reactor.onPause()
        }
    }

    AndroidView(

        factory = {
            reactor
        },

        modifier =
            modifier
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

            isSpeaking = {
                false
            },

            snackbarHost = {}
        )
    }
}
