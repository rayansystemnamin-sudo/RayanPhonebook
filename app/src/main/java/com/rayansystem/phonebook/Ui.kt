package com.rayansystem.phonebook

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

@Composable
fun RayanPhonebookRoot(activity: FragmentActivity) {
    var unlocked by remember { mutableStateOf(!BiometricLockHelper.isEnabled(activity)) }
    LaunchedEffect(Unit) {
        if (!unlocked) {
            BiometricLockHelper.authenticate(activity, { unlocked = true }, { Toast.makeText(activity, it, Toast.LENGTH_SHORT).show() })
        }
    }
    if (!unlocked) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF8FAFC)) {
            Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Image(painter = painterResource(id = R.drawable.logo), contentDescription = "مخاطبین رایان", modifier = Modifier.height(80.dp))
                Spacer(Modifier.height(16.dp))
                Text("مخاطبین رایان قفل است", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { BiometricLockHelper.authenticate(activity, { unlocked = true }, {}) }) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("باز کردن قفل با اثر انگشت / رمز")
                }
            }
        }
    } else {
        RayanPhonebookMainScreen()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RayanPhonebookMainScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { ContactsRepository(ctx) }
    val cloud = remember { CloudSyncManager(ctx) }

    var hasPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED
        )
    }

    var contacts by remember { mutableStateOf<List<ContactItem>>(emptyList()) }
    var trash by remember { mutableStateOf<List<ContactItem>>(emptyList()) }
    var groups by remember { mutableStateOf(listOf("خانواده", "همکاران", "مشتریان رایان سیستم")) }
    var selectedGroup by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(SmartFilter.ALL) }
    var sortOrder by remember { mutableStateOf(SortOrder.NAME_ASC) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var errText by remember { mutableStateOf<String?>(null) }

    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val selectionMode = selectedIds.isNotEmpty()

    var detailContact by remember { mutableStateOf<ContactItem?>(null) }
    var editContact by remember { mutableStateOf<ContactItem?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showCloudDialog by remember { mutableStateOf(false) }
    var showNewGroup by remember { mutableStateOf(false) }
    var showMoveGroup by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var phonePicker by remember { mutableStateOf<Pair<List<PhoneEntry>, Boolean>?>(null) }

    var vcfPreview by remember { mutableStateOf<List<ContactItem>?>(null) }
    var vcfSelected by remember { mutableStateOf<Set<Int>>(emptySet()) }

    var userEmail by remember { mutableStateOf(cloud.currentUserEmail()) }
    var appLock by remember { mutableStateOf(BiometricLockHelper.isEnabled(ctx)) }
    var autoBackup by remember { mutableStateOf(true) }
    var isSyncing by remember { mutableStateOf(false) }

    fun reload() {
        if (!hasPerm) return
        scope.launch {
            loading = true
            errText = null
            val r = withContext(Dispatchers.IO) { repo.loadContactsSingleQuery() }
            r.onSuccess { contacts = it }.onFailure { errText = it.message }
            loading = false
        }
    }

    DisposableEffect(userEmail) {
        val reg = if (userEmail != null) cloud.observeCloudContacts { cloudList ->
            val localNums = contacts.flatMap { it.phones.map { p -> p.normalizedNumber } }.toSet()
            val incoming = cloudList.filter { c -> c.phones.any { it.normalizedNumber !in localNums } }
            if (incoming.isNotEmpty()) contacts = contacts + incoming
        } else null
        onDispose { reg?.remove() }
    }

    val googleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        scope.launch {
            try {
                val acc = GoogleSignIn.getSignedInAccountFromIntent(res.data).getResult(ApiException::class.java)
                val cred = GoogleAuthProvider.getCredential(acc.idToken, null)
                val authRes = FirebaseAuth.getInstance().signInWithCredential(cred).await()
                userEmail = authRes.user?.email
                cloud.setScheduledBackup(autoBackup)
                Toast.makeText(ctx, "ورود موفق: \$userEmail", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                Toast.makeText(ctx, "خطا در ورود گوگل (فایل google-services.json را بررسی کنید)", Toast.LENGTH_LONG).show()
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { p ->
        hasPerm = p[Manifest.permission.READ_CONTACTS] == true && p[Manifest.permission.WRITE_CONTACTS] == true
        if (hasPerm) reload()
    }

    val vcfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                when (val r = withContext(Dispatchers.IO) { VcfManager.parseVcfUri(ctx, uri) }) {
                    is VcfParseResult.Success -> { vcfPreview = r.contacts; vcfSelected = r.contacts.indices.toSet() }
                    is VcfParseResult.Error -> Toast.makeText(ctx, r.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    LaunchedEffect(hasPerm) {
        if (hasPerm) reload()
        else permLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS))
    }

    val dupSet = remember(contacts) {
        contacts.flatMap { it.phones.map { p -> p.normalizedNumber } }.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
    }

    val visibleList = remember(contacts, trash, filter, selectedGroup, query, sortOrder, dupSet) {
        val base = if (filter == SmartFilter.TRASH) trash else contacts
        val filtered = base.filter { c ->
            val q = PhoneNumberFormatter.convertDigitsToEnglish(query)
            val mSearch = query.isBlank() || c.displayName.contains(query, true) ||
                    c.phones.any { it.normalizedNumber.contains(q) } || c.groups.any { it.contains(query, true) }
            val mFilter = when (filter) {
                SmartFilter.ALL -> true
                SmartFilter.FAVORITES -> c.isStarred
                SmartFilter.NO_NUMBER -> !c.hasPhone
                SmartFilter.NO_NAME -> !c.hasName
                SmartFilter.DUPLICATES -> c.phones.any { it.normalizedNumber in dupSet }
                SmartFilter.NO_GROUP -> c.groups.isEmpty()
                SmartFilter.TRASH -> true
            }
            val mGrp = selectedGroup == null || c.groups.contains(selectedGroup)
            mSearch && mFilter && mGrp
        }
        when (sortOrder) {
            SortOrder.NAME_ASC -> filtered.sortedBy { it.displayName.ifBlank { "ی" } }
            SortOrder.RECENT_UPDATED -> filtered.sortedByDescending { it.lastUpdated }
            SortOrder.DATE_CREATED -> filtered.sortedByDescending { it.id }
        }
    }

    if (detailContact != null) {
        ContactDetailPage(
            contact = detailContact!!,
            onBack = { detailContact = null },
            onCall = {
                val p = detailContact!!.phones
                if (p.size == 1) openPhoneDialer(ctx, p.first().normalizedNumber)
                else if (p.size > 1) phonePicker = Pair(p, false)
            },
            onSms = {
                val p = detailContact!!.phones
                if (p.size == 1) openPhoneSms(ctx, p.first().normalizedNumber)
                else if (p.size > 1) phonePicker = Pair(p, true)
            },
            onEdit = { editContact = detailContact },
            onShare = { shareContactText(ctx, detailContact!!) },
            onToggleFav = {
                val t = detailContact!!
                contacts = contacts.map { if (it.id == t.id) it.copy(isStarred = !it.isStarred) else it }
                detailContact = t.copy(isStarred = !t.isStarred)
            },
            onDelete = {
                val t = detailContact!!
                trash = trash + t
                contacts = contacts.filterNot { it.id == t.id }
                detailContact = null
                Toast.makeText(ctx, "به سطل زباله منتقل شد", Toast.LENGTH_SHORT).show()
            }
        )
    } else {
        Scaffold(
            topBar = {
                if (selectionMode) {
                    TopAppBar(
                        title = { Text("\${selectedIds.size} انتخاب شده", fontWeight = FontWeight.Bold) },
                        navigationIcon = { IconButton(onClick = { selectedIds = emptySet() }) { Icon(Icons.Default.Close, null) } },
                        actions = {
                            IconButton(onClick = {
                                selectedIds = if (selectedIds.size == visibleList.size) emptySet() else visibleList.map { it.id }.toSet()
                            }) { Icon(Icons.Default.SelectAll, contentDescription = "انتخاب همه") }
                            IconButton(onClick = { showMoveGroup = true }) { Icon(Icons.Default.Label, contentDescription = "دسته") }
                            IconButton(onClick = {
                                shareContactsVcf(ctx, visibleList.filter { it.id in selectedIds })
                            }) { Icon(Icons.Default.Share, contentDescription = "خروجی VCF") }
                            IconButton(onClick = { showDeleteConfirm = true }) { Icon(Icons.Default.Delete, contentDescription = "حذف", tint = Color.Red) }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFFE3F2FD))
                    )
                } else {
                    Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Surface(shape = RoundedCornerShape(28.dp), color = Color(0xFFF1F5F9), modifier = Modifier.fillMaxWidth().height(54.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp)) {
                                Image(painter = painterResource(id = R.drawable.ic_launcher), contentDescription = null, modifier = Modifier.size(30.dp))
                                TextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    placeholder = { Text("جستجو در \${contacts.size} مخاطب رایان...", fontSize = 13.sp) },
                                    singleLine = true,
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = Color.Transparent,
                                        unfocusedContainerColor = Color.Transparent,
                                        focusedIndicatorColor = Color.Transparent,
                                        unfocusedIndicatorColor = Color.Transparent
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, null) }
                                IconButton(onClick = { showCloudDialog = true }) {
                                    Icon(Icons.Default.CloudSync, null, tint = if (userEmail != null) Color(0xFF388E3C) else Color(0xFF1565C0))
                                }
                                IconButton(onClick = { vcfLauncher.launch(arrayOf("text/x-vcard", "text/vcard", "*/*")) }) {
                                    Icon(Icons.Default.FileUpload, null, tint = Color(0xFF1565C0))
                                }
                                IconButton(onClick = { showAbout = true }) {
                                    Icon(Icons.Default.Info, null, tint = Color(0xFF388E3C))
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(SmartFilter.entries) { f ->
                                val cnt = when (f) {
                                    SmartFilter.ALL -> contacts.size
                                    SmartFilter.FAVORITES -> contacts.count { it.isStarred }
                                    SmartFilter.NO_NUMBER -> contacts.count { !it.hasPhone }
                                    SmartFilter.NO_NAME -> contacts.count { !it.hasName }
                                    SmartFilter.DUPLICATES -> contacts.count { c -> c.phones.any { it.normalizedNumber in dupSet } }
                                    SmartFilter.NO_GROUP -> contacts.count { it.groups.isEmpty() }
                                    SmartFilter.TRASH -> trash.size
                                }
                                FilterChip(
                                    selected = filter == f,
                                    onClick = { filter = f; selectedGroup = null },
                                    label = { Text("\${f.title} (\$cnt)", fontSize = 12.sp) }
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                items(groups) { g ->
                                    val gCnt = contacts.count { it.groups.contains(g) }
                                    AssistChip(onClick = { selectedGroup = if (selectedGroup == g) null else g }, label = { Text("\$g (\$gCnt)", fontSize = 11.sp) })
                                }
                                item {
                                    AssistChip(onClick = { showNewGroup = true }, label = { Text("+ دسته جدید", fontSize = 11.sp, color = Color(0xFF388E3C)) })
                                }
                            }
                            if (filter == SmartFilter.DUPLICATES && visibleList.size > 1) {
                                TextButton(onClick = {
                                    contacts = mergeDuplicates(contacts)
                                    Toast.makeText(ctx, "مخاطبین تکراری ادغام شدند", Toast.LENGTH_LONG).show()
                                }) { Text("ادغام خودکار", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
            },
            floatingActionButton = {
                FloatingActionButton(onClick = { showAdd = true }, containerColor = Color(0xFF1565C0), contentColor = Color.White, shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Default.PersonAdd, contentDescription = "جدید")
                }
            }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                when {
                    !hasPerm -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("دسترسی به دفترچه تلفن لازم است.")
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { permLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) }) {
                            Text("اعطای دسترسی")
                        }
                    }
                    loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    errText != null -> Text(errText!!, color = Color.Red, Modifier.align(Alignment.Center))
                    visibleList.isEmpty() -> Text("مخاطبی یافت نشد.", color = Color.Gray, Modifier.align(Alignment.Center))
                    else -> LazyColumn(contentPadding = PaddingValues(bottom = 84.dp, top = 6.dp, start = 12.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(visibleList, key = { it.id }) { c ->
                            val isSel = c.id in selectedIds
                            ContactRowCard(
                                contact = c,
                                isSelected = isSel,
                                onClick = {
                                    if (selectionMode) selectedIds = if (isSel) selectedIds - c.id else selectedIds + c.id
                                    else detailContact = c
                                },
                                onLongClick = { selectedIds = if (isSel) selectedIds - c.id else selectedIds + c.id },
                                onQuickCall = {
                                    if (c.phones.size == 1) openPhoneDialer(ctx, c.primaryPhone)
                                    else if (c.phones.size > 1) phonePicker = Pair(c.phones, false)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCloudDialog) {
        AlertDialog(
            onDismissRequest = { showCloudDialog = false },
            title = { Text("همگام‌سازی ابری و قفل امنیتی") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (userEmail != null) "حساب متصل: \$userEmail" else "حساب گوگل متصل نیست", fontWeight = FontWeight.Bold)
                    if (userEmail == null) {
                        Button(onClick = {
                            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).requestEmail().build()
                            googleLauncher.launch(GoogleSignIn.getClient(ctx, gso).signInIntent)
                        }, modifier = Modifier.fillMaxWidth()) { Text("ورود با حساب Google") }
                    } else {
                        Button(enabled = !isSyncing, onClick = {
                            scope.launch {
                                isSyncing = true
                                val res = cloud.uploadContacts(contacts)
                                isSyncing = false
                                res.onSuccess { Toast.makeText(ctx, "\$it مخاطب همگام شد", Toast.LENGTH_SHORT).show() }
                                   .onFailure { Toast.makeText(ctx, it.message, Toast.LENGTH_LONG).show() }
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text(if (isSyncing) "در حال ارسال..." else "همگام‌سازی فوری") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = autoBackup, onCheckedChange = { autoBackup = it; cloud.setScheduledBackup(it) })
                            Text("بکاپ خودکار روزانه در فضای ابری", fontSize = 13.sp)
                        }
                        OutlinedButton(onClick = { cloud.signOut(); userEmail = null }, modifier = Modifier.fillMaxWidth()) { Text("خروج از حساب") }
                    }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("قفل برنامه با اثر انگشت / رمز", modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(checked = appLock, onCheckedChange = { appLock = it; BiometricLockHelper.setEnabled(ctx, it) })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCloudDialog = false }) { Text("بستن") } }
        )
    }

    if (phonePicker != null) {
        val (nums, isSms) = phonePicker!!
        AlertDialog(
            onDismissRequest = { phonePicker = null },
            title = { Text(if (isSms) "انتخاب شماره برای پیامک" else "انتخاب شماره برای تماس") },
            text = {
                Column {
                    nums.forEach { p ->
                        ListItem(
                            headlineContent = { Text(p.normalizedNumber, fontWeight = FontWeight.Bold) },
                            supportingContent = { Text(p.label) },
                            modifier = Modifier.clickable {
                                phonePicker = null
                                if (isSms) openPhoneSms(ctx, p.normalizedNumber) else openPhoneDialer(ctx, p.normalizedNumber)
                            }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { phonePicker = null }) { Text("بستن") } }
        )
    }

    if (vcfPreview != null) {
        val list = vcfPreview!!
        AlertDialog(
            onDismissRequest = { vcfPreview = null },
            title = { Text("پیش‌نمایش وارد کردن (\${vcfSelected.size} از \${list.size})") },
            text = {
                Column(Modifier.heightIn(max = 350.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = vcfSelected.size == list.size, onCheckedChange = { vcfSelected = if (it) list.indices.toSet() else emptySet() })
                        Text("انتخاب همه", fontWeight = FontWeight.Bold)
                    }
                    HorizontalDivider()
                    LazyColumn {
                        items(list.size) { idx ->
                            val item = list[idx]
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                                vcfSelected = if (idx in vcfSelected) vcfSelected - idx else vcfSelected + idx
                            }) {
                                Checkbox(checked = idx in vcfSelected, onCheckedChange = null)
                                Column {
                                    Text(item.displayName.ifBlank { "بدون نام" }, fontWeight = FontWeight.SemiBold)
                                    Text(item.primaryPhone.ifBlank { "بدون شماره" }, fontSize = 12.sp, color = Color.Gray)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val chosen = vcfSelected.map { list[it] }
                    vcfPreview = null
                    scope.launch {
                        withContext(Dispatchers.IO) { chosen.forEach { repo.insertContact(it) } }
                        reload()
                        Toast.makeText(ctx, "\${chosen.size} مخاطب وارد شد", Toast.LENGTH_LONG).show()
                    }
                }) { Text("تأیید (\${vcfSelected.size})") }
            },
            dismissButton = { TextButton(onClick = { vcfPreview = null }) { Text("انصراف") } }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("حذف گروهی") },
            text = { Text("آیا از حذف \${selectedIds.size} مخاطب مطمئن هستید؟") },
            confirmButton = {
                Button(colors = ButtonDefaults.buttonColors(containerColor = Color.Red), onClick = {
                    val ids = selectedIds.toList()
                    trash = trash + contacts.filter { it.id in selectedIds }
                    contacts = contacts.filterNot { it.id in selectedIds }
                    selectedIds = emptySet()
                    showDeleteConfirm = false
                    scope.launch(Dispatchers.IO) { repo.deleteContacts(ids) }
                }) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("انصراف") } }
        )
    }

    if (showNewGroup) {
        var gName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewGroup = false },
            title = { Text("ایجاد دسته جدید") },
            text = { OutlinedTextField(value = gName, onValueChange = { gName = it }, label = { Text("نام دسته") }) },
            confirmButton = {
                Button(onClick = {
                    if (gName.isNotBlank() && gName !in groups) groups = groups + gName.trim()
                    showNewGroup = false
                }) { Text("ایجاد") }
            },
            dismissButton = { TextButton(onClick = { showNewGroup = false }) { Text("لغو") } }
        )
    }

    if (showMoveGroup) {
        AlertDialog(
            onDismissRequest = { showMoveGroup = false },
            title = { Text("انتقال به دسته") },
            text = {
                Column {
                    groups.forEach { g ->
                        ListItem(headlineContent = { Text(g) }, modifier = Modifier.clickable {
                            contacts = contacts.map { c -> if (c.id in selectedIds && g !in c.groups) c.copy(groups = c.groups + g) else c }
                            selectedIds = emptySet()
                            showMoveGroup = false
                        })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMoveGroup = false }) { Text("بستن") } }
        )
    }

    if (showAdd || editContact != null) {
        val t = editContact
        var n by remember { mutableStateOf(t?.displayName ?: "") }
        var p by remember { mutableStateOf(t?.primaryPhone ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editContact = null },
            title = { Text(if (t == null) "مخاطب جدید" else "ویرایش مخاطب") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = n, onValueChange = { n = it }, label = { Text("نام") })
                    OutlinedTextField(value = p, onValueChange = { p = it }, label = { Text("شماره تلفن") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    val norm = PhoneNumberFormatter.normalizeIranianNumber(p)
                    val item = ContactItem(id = t?.id ?: System.currentTimeMillis(), displayName = n.trim(), phones = if (norm.isNotBlank()) listOf(PhoneEntry(p, norm)) else emptyList())
                    if (t == null) scope.launch { withContext(Dispatchers.IO) { repo.insertContact(item) }; reload() }
                    else { contacts = contacts.map { if (it.id == t.id) item else it }; detailContact = item }
                    showAdd = false; editContact = null
                }) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editContact = null }) { Text("لغو") } }
        )
    }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text("مخاطبین رایان") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painter = painterResource(id = R.drawable.logo), contentDescription = "رایان سیستم نمین", modifier = Modifier.height(70.dp))
                    Text("طراحی و توسعه: رایان سیستم نمین", fontWeight = FontWeight.Bold)
                    Text("نسخه: \${BuildConfig.VERSION_NAME} (Build \${BuildConfig.VERSION_CODE})")
                    HorizontalDivider()
                    Text("ارتباط و گزارش اشکال با سازنده:", fontWeight = FontWeight.SemiBold)
                    Text("واتساپ و تلگرام: 09214797283")
                    Text("ایمیل: rayansystem.namin@gmail.com")
                }
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("بستن") } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContactRowCard(contact: ContactItem, isSelected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, onQuickCall: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) Color(0xFFBBDEFB) else Color.White,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(44.dp).clip(CircleShape).background(if (isSelected) Color(0xFF1565C0) else Color(0xFFE3F2FD))) {
                if (isSelected) Icon(Icons.Default.Check, null, tint = Color.White)
                else Text(contact.displayName.firstOrNull()?.toString() ?: "#", fontWeight = FontWeight.Bold, color = Color(0xFF1565C0), fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(contact.displayName.ifBlank { "بدون نام" }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(contact.primaryPhone.ifBlank { "بدون شماره" }, fontSize = 13.sp, color = Color.Gray)
            }
            if (contact.hasPhone) IconButton(onClick = onQuickCall) { Icon(Icons.Default.Call, null, tint = Color(0xFF388E3C)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactDetailPage(
    contact: ContactItem,
    onBack: () -> Unit,
    onCall: () -> Unit,
    onSms: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onToggleFav: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = {
                    IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, null) }
                    IconButton(onClick = onToggleFav) {
                        Icon(if (contact.isStarred) Icons.Default.Star else Icons.Default.StarBorder, null, tint = if (contact.isStarred) Color(0xFFFFB300) else Color.Gray)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(if (contact.isStarred) "حذف از علاقه‌مندی‌ها" else "افزودن به علاقه‌مندی‌ها") }, onClick = { menu = false; onToggleFav() })
                            DropdownMenuItem(text = { Text("حذف مخاطب", color = Color.Red) }, onClick = { menu = false; onDelete() })
                        }
                    }
                }
            )
        }
    ) { pad ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(12.dp))
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(96.dp).clip(CircleShape).background(Color(0xFF1565C0))) {
                Text(contact.displayName.firstOrNull()?.toString() ?: "?", fontSize = 38.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
            Spacer(Modifier.height(14.dp))
            Text(contact.displayName.ifBlank { "بدون نام" }, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
                DetailBtn("تماس", Icons.Default.Call, contact.hasPhone, onCall)
                DetailBtn("پیامک", Icons.AutoMirrored.Filled.Message, contact.hasPhone, onSms)
                DetailBtn("ویرایش", Icons.Default.Edit, true, onEdit)
                DetailBtn("اشتراک‌گذاری", Icons.Default.Share, true, onShare)
            }
            Spacer(Modifier.height(24.dp))
            Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFFF1F5F9), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("اطلاعات تماس", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (contact.phones.isEmpty()) Text("شماره‌ای ثبت نشده است.", color = Color.Gray, fontSize = 13.sp)
                    else {
                        val ctx = LocalContext.current
                        contact.phones.forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { openPhoneDialer(ctx, p.normalizedNumber) }) {
                                Icon(Icons.Default.Phone, null, tint = Color(0xFF1565C0))
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(p.normalizedNumber, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text(p.label, fontSize = 12.sp, color = Color.Gray)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DetailBtn(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(50.dp)) { Icon(icon, null) }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 12.sp, color = if (enabled) Color.Black else Color.Gray)
    }
}
