package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MonetizationOn
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.CoinPackage
import com.example.domain.model.DashboardQuickMenu
import com.example.domain.model.isPromoBannerEligible
import com.example.ui.components.AdaptiveCenteredPane
import com.example.ui.components.CoinLetterBadge
import com.example.ui.components.CoinPromoPosterDialog
import com.example.ui.components.HeaderCoinSummaryChip
import com.example.ui.components.HeaderNotificationPopupDialog
import com.example.ui.components.HeaderNotificationStrip
import com.example.ui.components.OfflineModeBanner
import com.example.ui.components.ProfileCompletionPopupDialog
import com.example.ui.components.SyncStatusPill
import com.example.ui.components.UserAvatar
import com.example.ui.components.WelcomeTopPopupBanner
import com.example.ui.theme.DangerRed
import com.example.ui.theme.PrimaryBlue
import com.example.ui.theme.PrimaryBlueContainer
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateBackground
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import com.example.ui.viewmodel.KasirViewModel
import kotlinx.coroutines.launch

enum class OwnerPage(val title: String, val isDrawerRoot: Boolean) {
    DASHBOARD("Dashboard", true),
    POS("Transaksi (POS)", true),
    PRODUK("Produk", true),
    PESANAN("Daftar Pesanan", true),
    RIWAYAT("Riwayat Penjualan", true),
    PELANGGAN("Pelanggan", true),
    MANAJEMEN_KASIR("Daftar Karyawan", true),
    LAPORAN("Laporan", true),
    TAMBAHAN("Tambahan", true),
    PUSAT_COIN("Pusat Coin", true),
    ATUR_AKSES_CEPAT("Atur Akses Cepat", true),
    PENGATURAN("Pengaturan", true),
    CHECKOUT("Pembayaran", false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OwnerMainScreen(
    viewModel: KasirViewModel,
    onOpenRoleSelect: () -> Unit = {},
    onLogout: () -> Unit
) {
    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val storeSettings by viewModel.storeSettings.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val profileSetupCompleted by viewModel.profileSetupCompleted.collectAsStateWithLifecycle()
    val savedOwnerProfile by viewModel.savedOwnerProfile.collectAsStateWithLifecycle()
    val localDailyUsed by viewModel.localDailyTransactionCount.collectAsStateWithLifecycle()
    val coinState by viewModel.coinUiState.collectAsStateWithLifecycle()
    val shouldAutoOpenPusatCoin by viewModel.shouldAutoOpenPusatCoin.collectAsStateWithLifecycle()
    val welcomeTopPopup by viewModel.welcomeTopPopup.collectAsStateWithLifecycle()
    val lowCoinTopBannerNotification by viewModel.lowCoinTopBannerNotification.collectAsStateWithLifecycle()
    val lowCoinPopupNotification by viewModel.lowCoinPopupNotification.collectAsStateWithLifecycle()
    val coinBindingNotification by viewModel.coinBindingNotification.collectAsStateWithLifecycle()
    val coinBindingPopupNotification by viewModel.coinBindingPopupNotification.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var currentPage by remember { mutableStateOf(OwnerPage.DASHBOARD) }
    var activePromoDialogPackage by remember { mutableStateOf<CoinPackage?>(null) }
    var sessionShownPromoIds by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { message ->
            if (message.isNotBlank()) {
                snackbarHostState.showSnackbar(
                    message = message,
                    duration = SnackbarDuration.Long
                )
            }
        }
    }

    LaunchedEffect(shouldAutoOpenPusatCoin) {
        if (shouldAutoOpenPusatCoin) {
            currentPage = OwnerPage.PUSAT_COIN
            viewModel.consumeAutoOpenPusatCoin()
        }
    }

    LaunchedEffect(coinState.packages, profileSetupCompleted, lowCoinPopupNotification, coinBindingPopupNotification, currentPage) {
        if (!profileSetupCompleted || lowCoinPopupNotification != null || coinBindingPopupNotification != null || activePromoDialogPackage != null) {
            return@LaunchedEffect
        }
        if (currentPage == OwnerPage.PUSAT_COIN || currentPage == OwnerPage.CHECKOUT) {
            return@LaunchedEffect
        }
        val now = System.currentTimeMillis()
        val eligible = coinState.packages.filter { isPromoBannerEligible(it) }
        for (pkg in eligible) {
            if (pkg.id in sessionShownPromoIds) continue
            val intervalMs = pkg.promoIntervalMinutes.coerceAtLeast(0) * 60_000L
            val lastShown = viewModel.getPromoLastShownMs(pkg.id)
            val shouldShow = if (intervalMs <= 0L) true else (lastShown <= 0L || (now - lastShown) >= intervalMs)
            if (shouldShow) {
                sessionShownPromoIds = sessionShownPromoIds + pkg.id
                viewModel.markPromoShownNow(pkg.id)
                activePromoDialogPackage = pkg
                break
            }
        }
    }

    var produkInitialSubPage by remember { mutableStateOf(ProdukSubPage.MENU) }
    var produkNavNonce by remember { mutableIntStateOf(0) }
    var laporanInitialSubPage by remember { mutableStateOf(LaporanSubPage.MENU) }
    var laporanNavNonce by remember { mutableIntStateOf(0) }
    var tambahanInitialSubPage by remember { mutableStateOf(TambahanSubPage.MENU) }
    var tambahanNavNonce by remember { mutableIntStateOf(0) }

    BackHandler(enabled = currentPage != OwnerPage.DASHBOARD || drawerState.isOpen) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            currentPage == OwnerPage.CHECKOUT -> currentPage = OwnerPage.POS
            currentPage != OwnerPage.DASHBOARD -> currentPage = OwnerPage.DASHBOARD
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isTabletWidth = maxWidth >= 600.dp
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = PureWhite,
                modifier = Modifier
                    .width(300.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // 1. Profil Header Owner
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    PrimaryBlueContainer.copy(alpha = 0.62f),
                                    PrimaryBlueContainer.copy(alpha = 0.22f)
                                )
                            )
                        )
                        .statusBarsPadding()
                        .padding(20.dp)
                ) {
                    val resolvedOwnerName = currentUser?.nama.orEmpty().ifBlank { savedOwnerProfile.first }
                    UserAvatar(
                        fotoUrl = currentUser?.fotoUrl.orEmpty().ifBlank { savedOwnerProfile.second },
                        name = resolvedOwnerName.ifBlank { "?" },
                        sizeDp = 62
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = resolvedOwnerName.ifBlank { "Nama Belum Diatur" },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = SlateTextPrimary
                    )
                    Text(
                        text = if (session.isCloudDatabase) {
                            session.connectionLabel.ifBlank { currentUser?.email.orEmpty() }
                        } else {
                            currentUser?.role ?: "Owner"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextSecondary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = storeSettings.namaWarung,
                        style = MaterialTheme.typography.labelMedium,
                        color = PrimaryBlue
                    )
                }

                HorizontalDivider(color = SlateBorder)
                Spacer(Modifier.height(8.dp))

                val drawerItems = listOf(
                    Triple(OwnerPage.DASHBOARD, Icons.Default.Dashboard, "drawer_dashboard"),
                    Triple(OwnerPage.POS, Icons.Default.PointOfSale, "drawer_pos"),
                    Triple(OwnerPage.PRODUK, Icons.Default.Inventory2, "drawer_produk"),
                    Triple(OwnerPage.PESANAN, Icons.Default.ReceiptLong, "drawer_pesanan"),
                    Triple(OwnerPage.RIWAYAT, Icons.Default.History, "drawer_riwayat"),
                    Triple(OwnerPage.PELANGGAN, Icons.Default.People, "drawer_pelanggan"),
                    Triple(OwnerPage.MANAJEMEN_KASIR, Icons.Default.Group, "drawer_manajemen_kasir"),
                    Triple(OwnerPage.LAPORAN, Icons.Default.Assessment, "drawer_laporan"),
                    Triple(OwnerPage.TAMBAHAN, Icons.Default.Apps, "drawer_tambahan"),
                    Triple(OwnerPage.PUSAT_COIN, Icons.Default.MonetizationOn, "drawer_pusat_coin"),
                    Triple(OwnerPage.ATUR_AKSES_CEPAT, Icons.Default.DashboardCustomize, "drawer_atur_akses_cepat"),
                    Triple(OwnerPage.PENGATURAN, Icons.Default.Settings, "drawer_pengaturan")
                )

                drawerItems.forEach { (page, icon, tag) ->
                    NavigationDrawerItem(
                        label = { Text(page.title) },
                        selected = currentPage == page,
                        onClick = {
                            when (page) {
                                OwnerPage.PRODUK -> {
                                    produkInitialSubPage = ProdukSubPage.MENU
                                    produkNavNonce++
                                }
                                OwnerPage.LAPORAN -> {
                                    laporanInitialSubPage = LaporanSubPage.MENU
                                    laporanNavNonce++
                                }
                                OwnerPage.TAMBAHAN -> {
                                    tambahanInitialSubPage = TambahanSubPage.MENU
                                    tambahanNavNonce++
                                }
                                else -> Unit
                            }
                            currentPage = page
                            scope.launch { drawerState.close() }
                        },
                        icon = {
                            if (page == OwnerPage.PUSAT_COIN) {
                                CoinLetterBadge(sizeDp = 22)
                            } else {
                                Icon(icon, contentDescription = null)
                            }
                        },
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = PrimaryBlueContainer,
                            selectedIconColor = PrimaryBlue,
                            selectedTextColor = PrimaryBlue
                        ),
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                            .testTag(tag)
                    )
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = SlateBorder)
                NavigationDrawerItem(
                    label = { Text("Logout", color = DangerRed) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        viewModel.logout(onLogout)
                    },
                    icon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = DangerRed) },
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isTabletWidth) {
                NavigationRail(
                    containerColor = PureWhite,
                    header = {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    if (drawerState.isOpen) drawerState.close() else drawerState.open()
                                }
                            },
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .testTag("owner_hamburger_button")
                        ) {
                            Icon(Icons.Default.Menu, contentDescription = "Menu Sidebar Lengkap")
                        }
                    },
                    modifier = Modifier
                        .fillMaxHeight()
                        .testTag("owner_tablet_navigation_rail")
                ) {
                    val railItems = listOf(
                        Triple(OwnerPage.DASHBOARD, Icons.Default.Dashboard, "Home"),
                        Triple(OwnerPage.POS, Icons.Default.PointOfSale, "POS"),
                        Triple(OwnerPage.PRODUK, Icons.Default.Inventory2, "Produk"),
                        Triple(OwnerPage.PESANAN, Icons.Default.ReceiptLong, "Pesanan"),
                        Triple(OwnerPage.RIWAYAT, Icons.Default.History, "Riwayat"),
                        Triple(OwnerPage.PELANGGAN, Icons.Default.People, "Pelanggan"),
                        Triple(OwnerPage.LAPORAN, Icons.Default.Assessment, "Laporan"),
                        Triple(OwnerPage.PUSAT_COIN, Icons.Default.MonetizationOn, "Coin"),
                        Triple(OwnerPage.PENGATURAN, Icons.Default.Settings, "Atur")
                    )
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        railItems.forEach { (page, icon, shortTitle) ->
                            NavigationRailItem(
                                selected = currentPage == page,
                                onClick = {
                                    when (page) {
                                        OwnerPage.PRODUK -> {
                                            produkInitialSubPage = ProdukSubPage.MENU
                                            produkNavNonce++
                                        }
                                        OwnerPage.LAPORAN -> {
                                            laporanInitialSubPage = LaporanSubPage.MENU
                                            laporanNavNonce++
                                        }
                                        else -> Unit
                                    }
                                    currentPage = page
                                },
                                icon = {
                                    if (page == OwnerPage.PUSAT_COIN) {
                                        CoinLetterBadge(sizeDp = 22)
                                    } else {
                                        Icon(icon, contentDescription = page.title)
                                    }
                                },
                                label = {
                                    Text(
                                        text = shortTitle,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = PrimaryBlue,
                                    selectedTextColor = PrimaryBlue,
                                    indicatorColor = PrimaryBlueContainer
                                ),
                                modifier = Modifier.testTag("owner_rail_${page.name.lowercase()}")
                            )
                        }
                    }
                }
                VerticalDivider(color = SlateBorder, modifier = Modifier.fillMaxHeight())
            }
        Scaffold(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            containerColor = SlateBackground,
            topBar = {
                Surface(
                    color = PureWhite,
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .heightIn(min = 56.dp)
                            .padding(horizontal = if (isTabletWidth) 12.dp else 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!currentPage.isDrawerRoot) {
                                IconButton(
                                    onClick = {
                                        currentPage = if (currentPage == OwnerPage.CHECKOUT) OwnerPage.POS else OwnerPage.DASHBOARD
                                    },
                                    modifier = Modifier.testTag("owner_back_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                                }
                            } else if (!isTabletWidth) {
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            if (drawerState.isOpen) drawerState.close() else drawerState.open()
                                        }
                                    },
                                    modifier = Modifier.testTag("owner_hamburger_button")
                                ) {
                                    Icon(Icons.Default.Menu, contentDescription = "Menu Sidebar")
                                }
                            }
                            Text(
                                text = currentPage.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = SlateTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        HeaderCoinSummaryChip(
                            coinState = coinState,
                            onClick = { currentPage = OwnerPage.PUSAT_COIN },
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )

                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SyncStatusPill(
                                syncStatus = syncStatus,
                                pendingCount = pendingSyncCount,
                                isCloudConnected = session.isCloudDatabase,
                                onClick = {
                                    if (session.isCloudDatabase) {
                                        viewModel.syncDatabase()
                                    } else {
                                        currentPage = OwnerPage.PUSAT_COIN
                                    }
                                }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
            ) {
                HorizontalDivider(color = SlateBorder.copy(alpha = 0.65f))
                HeaderNotificationStrip(
                    notification = coinBindingNotification,
                    onActionClick = { targetAction ->
                        when (targetAction) {
                            "PENGATURAN" -> currentPage = OwnerPage.PENGATURAN
                            "PUSAT_COIN", "SETUP_CLOUD" -> currentPage = OwnerPage.PUSAT_COIN
                        }
                    },
                    onDismiss = { viewModel.dismissCoinBindingNotification() }
                )
                HeaderNotificationStrip(
                    notification = lowCoinTopBannerNotification,
                    onActionClick = { targetAction ->
                        when (targetAction) {
                            "PENGATURAN" -> currentPage = OwnerPage.PENGATURAN
                            "PUSAT_COIN", "SETUP_CLOUD" -> currentPage = OwnerPage.PUSAT_COIN
                        }
                    },
                    onDismiss = { viewModel.dismissLowCoinTopBanner() }
                )
                OfflineModeBanner(
                    isOnline = isOnline,
                    pendingCount = pendingSyncCount,
                    isLocalLimitedMode = session.isLocalLimitedMode,
                    localDailyUsed = localDailyUsed
                )
                AnimatedContent(
                    targetState = currentPage,
                    transitionSpec = {
                        val easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                        (fadeIn(tween(220, easing = easing)) +
                            scaleIn(tween(220, easing = easing), initialScale = 0.988f))
                            .togetherWith(fadeOut(tween(160, easing = easing)))
                    },
                    label = "owner_page_transition",
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) { page ->
                    when (page) {
                        OwnerPage.DASHBOARD -> DashboardScreen(
                            viewModel = viewModel,
                            onOpenQuickMenu = { menu ->
                                when (menu) {
                                    DashboardQuickMenu.POS -> currentPage = OwnerPage.POS
                                    DashboardQuickMenu.PRODUK -> {
                                        produkInitialSubPage = ProdukSubPage.DAFTAR_PRODUK
                                        produkNavNonce++
                                        currentPage = OwnerPage.PRODUK
                                    }
                                    DashboardQuickMenu.GUDANG -> {
                                        produkInitialSubPage = ProdukSubPage.GUDANG
                                        produkNavNonce++
                                        currentPage = OwnerPage.PRODUK
                                    }
                                    DashboardQuickMenu.DISKON -> {
                                        produkInitialSubPage = ProdukSubPage.DISKON
                                        produkNavNonce++
                                        currentPage = OwnerPage.PRODUK
                                    }
                                    DashboardQuickMenu.AI_PRODUK -> {
                                        produkInitialSubPage = ProdukSubPage.AI_PRODUK
                                        produkNavNonce++
                                        currentPage = OwnerPage.PRODUK
                                    }
                                    DashboardQuickMenu.PESANAN -> currentPage = OwnerPage.PESANAN
                                    DashboardQuickMenu.RIWAYAT -> currentPage = OwnerPage.RIWAYAT
                                    DashboardQuickMenu.PELANGGAN -> currentPage = OwnerPage.PELANGGAN
                                    DashboardQuickMenu.MANAJEMEN_KASIR -> currentPage = OwnerPage.MANAJEMEN_KASIR
                                    DashboardQuickMenu.LAPORAN_KEUANGAN -> {
                                        laporanInitialSubPage = LaporanSubPage.MENU
                                        laporanNavNonce++
                                        currentPage = OwnerPage.LAPORAN
                                    }
                                    DashboardQuickMenu.LAYANAN -> {
                                        tambahanInitialSubPage = TambahanSubPage.LAYANAN
                                        tambahanNavNonce++
                                        currentPage = OwnerPage.TAMBAHAN
                                    }
                                    DashboardQuickMenu.LOG_AKTIVITAS -> {
                                        tambahanInitialSubPage = TambahanSubPage.LOG_AKTIVITAS
                                        tambahanNavNonce++
                                        currentPage = OwnerPage.TAMBAHAN
                                    }
                                    DashboardQuickMenu.GENERATE_BARCODE -> {
                                        tambahanInitialSubPage = TambahanSubPage.QR_CODE
                                        tambahanNavNonce++
                                        currentPage = OwnerPage.TAMBAHAN
                                    }
                                    DashboardQuickMenu.RETUR_PENJUALAN -> {
                                        tambahanInitialSubPage = TambahanSubPage.RETUR_PENJUALAN
                                        tambahanNavNonce++
                                        currentPage = OwnerPage.TAMBAHAN
                                    }
                                    DashboardQuickMenu.LOYALTY_VOUCHER -> {
                                        tambahanInitialSubPage = TambahanSubPage.LOYALTY_VOUCHER
                                        tambahanNavNonce++
                                        currentPage = OwnerPage.TAMBAHAN
                                    }
                                    DashboardQuickMenu.PUSAT_COIN -> {
                                        currentPage = OwnerPage.PUSAT_COIN
                                    }
                                }
                            },
                            onOpenPusatCoin = { currentPage = OwnerPage.PUSAT_COIN }
                        )
                        OwnerPage.POS -> PosScreen(
                            viewModel = viewModel,
                            onNavigateToCheckout = { currentPage = OwnerPage.CHECKOUT }
                        )
                        OwnerPage.CHECKOUT -> CheckoutScreen(
                            viewModel = viewModel,
                            onBack = { currentPage = OwnerPage.POS },
                            onOrderCompleted = { currentPage = OwnerPage.POS }
                        )
                        OwnerPage.PRODUK -> AdaptiveCenteredPane {
                            ProdukHubScreen(
                                viewModel = viewModel,
                                requestedSubPage = produkInitialSubPage,
                                navigationNonce = produkNavNonce
                            )
                        }
                        OwnerPage.PESANAN -> AdaptiveCenteredPane {
                            PendingOrdersScreen(viewModel = viewModel)
                        }
                        OwnerPage.RIWAYAT -> AdaptiveCenteredPane {
                            TransactionHistoryScreen(viewModel = viewModel)
                        }
                        OwnerPage.PELANGGAN -> AdaptiveCenteredPane {
                            CustomerManagementScreen(viewModel = viewModel)
                        }
                        OwnerPage.MANAJEMEN_KASIR -> AdaptiveCenteredPane {
                            CashierManagementScreen(viewModel = viewModel)
                        }
                        OwnerPage.LAPORAN -> AdaptiveCenteredPane {
                            LaporanHubScreen(
                                viewModel = viewModel,
                                requestedSubPage = laporanInitialSubPage,
                                navigationNonce = laporanNavNonce
                            )
                        }
                        OwnerPage.TAMBAHAN -> AdaptiveCenteredPane {
                            TambahanHubScreen(
                                viewModel = viewModel,
                                requestedSubPage = tambahanInitialSubPage,
                                navigationNonce = tambahanNavNonce
                            )
                        }
                        OwnerPage.PUSAT_COIN -> AdaptiveCenteredPane {
                            PusatCoinScreen(viewModel = viewModel)
                        }
                        OwnerPage.ATUR_AKSES_CEPAT -> AdaptiveCenteredPane {
                            AturAksesCepatScreen(viewModel = viewModel)
                        }
                        OwnerPage.PENGATURAN -> AdaptiveCenteredPane {
                            SettingsScreen(
                                viewModel = viewModel,
                                onLogout = { viewModel.logout(onLogout) }
                            )
                        }
                    }
                }
            }
        }
        }
    }

        WelcomeTopPopupBanner(
            message = welcomeTopPopup,
            onDismiss = { viewModel.dismissWelcomeTopPopup() },
            modifier = Modifier.align(Alignment.TopCenter)
        )
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .zIndex(25f)
        )
    } // end root Box

    if (profileSetupCompleted) {
        coinBindingPopupNotification?.let { bindingNotif ->
            HeaderNotificationPopupDialog(
                notification = bindingNotif,
                onActionClick = { target ->
                    when (target) {
                        "PENGATURAN" -> currentPage = OwnerPage.PENGATURAN
                        "PUSAT_COIN", "SETUP_CLOUD" -> currentPage = OwnerPage.PUSAT_COIN
                    }
                },
                onDismiss = { viewModel.dismissCoinBindingPopupNotification() }
            )
        }
        if (coinBindingPopupNotification == null) {
            lowCoinPopupNotification?.let { popupNotif ->
                HeaderNotificationPopupDialog(
                    notification = popupNotif,
                    onActionClick = { target ->
                        when (target) {
                            "PENGATURAN" -> currentPage = OwnerPage.PENGATURAN
                            "PUSAT_COIN", "SETUP_CLOUD" -> currentPage = OwnerPage.PUSAT_COIN
                        }
                    },
                    onDismiss = { viewModel.dismissLowCoinPopupNotification() }
                )
            }
        }
        if (coinBindingPopupNotification == null && lowCoinPopupNotification == null) {
            activePromoDialogPackage?.let { promoPkg ->
                CoinPromoPosterDialog(
                    pkg = promoPkg,
                    onClaimPromo = { pkg ->
                        viewModel.selectPromoPackage(pkg.id)
                        activePromoDialogPackage = null
                        currentPage = OwnerPage.PUSAT_COIN
                    },
                    onDismiss = { activePromoDialogPackage = null }
                )
            }
        }
    }

    if (!profileSetupCompleted && currentUser != null) {
        ProfileCompletionPopupDialog(
            initialOwnerName = savedOwnerProfile.first.ifBlank {
                com.example.domain.model.sanitizeDefaultOwnerName(currentUser?.nama.orEmpty())
            },
            initialStoreSettings = storeSettings,
            onSave = { ownerName, storeName, address, phone, receiptNote ->
                viewModel.completeOwnerAndStoreProfilePopup(
                    ownerName = ownerName,
                    storeName = storeName,
                    address = address,
                    phone = phone,
                    receiptNote = receiptNote
                )
            }
        )
    }
}
