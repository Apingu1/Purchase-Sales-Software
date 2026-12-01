package com.apingu.purchasesales.cloud

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.apingu.purchasesales.PurchaseSalesApplication
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Composable
fun CloudAccountGate(app: PurchaseSalesApplication,content: @Composable () -> Unit) {
    val auth=remember { FirebaseAuth.getInstance() }
    val state=remember { CloudState(app) }
    var user by remember { mutableStateOf(auth.currentUser) }
    var unlocked by remember { mutableStateOf(state.ready&&state.owner==auth.currentUser?.uid) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var verified by remember { mutableStateOf(auth.currentUser?.isEmailVerified==true) }
    var activationRequired by remember { mutableStateOf(false) }
    var confirmActivation by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    DisposableEffect(auth){
        val listener=FirebaseAuth.AuthStateListener { next ->
            user=next.currentUser
            unlocked=state.ready&&state.owner==next.currentUser?.uid
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }
    suspend fun initialize(takeover:Boolean){
        busy=true;message="";activationRequired=false
        try {
            val current=requireNotNull(auth.currentUser)
            current.reload().await()
            verified=current.isEmailVerified
            if(!verified){
                message="Check your inbox and verify your email address, then continue."
                return
            }
            CloudCoordinator.bootstrap(app,takeover)
            unlocked=state.ready&&state.owner==auth.currentUser?.uid
        }catch(e:PhoneActivationRequired){activationRequired=true}
        catch(e:Exception){message=e.message ?: "Setup could not complete. Local records remain unchanged."}
        finally{busy=false}
    }
    LaunchedEffect(Unit){
        if(auth.currentUser!=null&&!unlocked)initialize(false)
    }
    LaunchedEffect(unlocked){
        if(unlocked){CloudBackupWorker.periodic(app);CloudBackupWorker.now(app)}
    }
    if(unlocked&&user!=null&&state.owner==user?.uid){content();return}
    fun task(block:suspend ()->Unit){
        if(busy)return
        busy=true;message=""
        scope.launch{
            try{block()}catch(e:Exception){message=e.message ?: "Request failed"}
            finally{busy=false}
        }
    }
    val scheme=if(isSystemInDarkTheme())darkColorScheme()else lightColorScheme()
    MaterialTheme(colorScheme=scheme){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text("Purchase & Sales",style=MaterialTheme.typography.headlineMedium)
                Text("Business account",style=MaterialTheme.typography.titleLarge)
                Text("One login protects every business. Your app continues to work locally after initial setup.")
                if(user==null){
                    OutlinedTextField(email,{email=it},label={Text("Email address")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
                    OutlinedTextField(password,{password=it},label={Text("Password")},singleLine=true,
                        visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth(),enabled=!busy)
                    Button(enabled=!busy&&email.isNotBlank()&&password.isNotBlank(),modifier=Modifier.fillMaxWidth(),onClick={
                        task { auth.signInWithEmailAndPassword(email.trim(),password).await();password="";initialize(false) }
                    }){Text("Sign in")}
                    OutlinedButton(enabled=!busy&&email.isNotBlank()&&password.length>=6&&state.owner==null,modifier=Modifier.fillMaxWidth(),onClick={
                        task {
                            val newUser=auth.createUserWithEmailAndPassword(email.trim(),password).await().user
                            password=""
                            verified=false;activationRequired=false
                            requireNotNull(newUser).sendEmailVerification().await()
                            message="Verification email sent. Open the link in your inbox, then continue."
                        }
                    }){Text("Create account")}
                    TextButton(enabled=!busy&&email.isNotBlank(),onClick={
                        task {auth.sendPasswordResetEmail(email.trim()).await();message="If registered, check your email for reset instructions."}
                    }){Text("Forgot password?")}
                }else{
                    Text(user?.email.orEmpty())
                    if(!verified){
                        Text("Verify your email address to finish creating your account.")
                        Button(enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={scope.launch{initialize(false)}}){Text("I've verified my email")}
                        TextButton(enabled=!busy,onClick={task{requireNotNull(auth.currentUser).sendEmailVerification().await();message="Check your email for a verification link."}}){Text("Resend verification email")}
                    }else if(activationRequired){
                        Text("Your account is currently linked to another phone. Continue only if you want this phone to replace it.")
                        Button(enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={confirmActivation=true}){Text("Use this phone")}
                    }else{
                        Text("We're setting up your account and checking for existing records. Your local data will be kept.")
                        Button(enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={scope.launch{initialize(false)}}){Text("Continue")}
                    }
                    TextButton(enabled=!busy,onClick={auth.signOut();message="";verified=false;activationRequired=false}){Text("Sign out")}
                }
                if(busy){LinearProgressIndicator(Modifier.fillMaxWidth());Text("Setting up your account…")}
                if(message.isNotBlank())Text(message,color=MaterialTheme.colorScheme.error)
            }
        }
    }
    if(confirmActivation)AlertDialog(
        onDismissRequest={confirmActivation=false},
        title={Text("Use this phone?")},
        text={Text("This phone will replace your previous backup device. Existing different records will not be overwritten.")},
        confirmButton={TextButton(onClick={confirmActivation=false;scope.launch{initialize(true)}}){Text("Continue")}},
        dismissButton={TextButton(onClick={confirmActivation=false}){Text("Cancel")}}
    )
}

@Composable
fun CloudBackupStatusDialog(app: PurchaseSalesApplication,onDismiss:()->Unit) {
    val state=remember { CloudState(app) }
    val scope=rememberCoroutineScope()
    var status by remember { mutableStateOf(state.status) }
    var last by remember { mutableLongStateOf(state.lastSuccess) }
    var revision by remember { mutableLongStateOf(state.revision) }
    var pending by remember { mutableStateOf(state.dirty>state.synced) }
    var history by remember { mutableStateOf(emptyList<String>()) }
    var error by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf(false) }
    var signOut by remember { mutableStateOf(false) }
    LaunchedEffect(Unit){
        while(true){status=state.status;last=state.lastSuccess;revision=state.revision;pending=state.dirty>state.synced;delay(1000)}
    }
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")){uri->
        if(uri!=null)scope.launch{
            exporting=true;error=""
            val root=File(app.noBackupFilesDir,"manual-export-"+UUID.randomUUID()).apply{mkdirs()}
            try{
                CloudMutationGate.mutex.withLock { SnapshotCapture.capture(app.workspaces,root) }
                withContext(Dispatchers.IO){
                    val output=requireNotNull(app.contentResolver.openOutputStream(uri))
                    ZipOutputStream(output).use{zip->
                        root.walkTopDown().filter{it.isFile}.forEach{file->
                            val path=file.relativeTo(root).invariantSeparatorsPath
                            require(safeBackupPath(path))
                            zip.putNextEntry(ZipEntry(path));file.inputStream().use{it.copyTo(zip)};zip.closeEntry()
                        }
                    }
                }
                error="Manual backup exported. Keep it in a secure location."
            }catch(e:Exception){error=e.message ?: "Export failed"}
            finally{withContext(Dispatchers.IO){root.deleteRecursively()};exporting=false}
        }
    }
    AlertDialog(onDismissRequest={if(!exporting)onDismiss()},title={Text("Cloud Backup & Recovery")},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(FirebaseAuth.getInstance().currentUser?.email.orEmpty())
                Text("Status: "+status)
                Text("Last successful backup: "+if(last==0L)"None" else DateFormat.getDateTimeInstance().format(Date(last)))
                Text("Cloud revision: $revision")
                Text(if(pending)"Local changes are awaiting backup." else "No pending changes recorded.")
                Text("Automatic backup covers all businesses. A new phone restores the latest verified backup after sign-in.")
                Button(onClick={CloudBackupWorker.now(app)},modifier=Modifier.fillMaxWidth()){Text("Back up now")}
                OutlinedButton(onClick={
                    scope.launch {
                        try{
                            val uid=requireNotNull(FirebaseAuth.getInstance().currentUser).uid
                            val a=CloudApi(uid).history().getJSONArray("backups")
                            history=(0 until a.length()).map{n->a.getJSONObject(n).let{"Revision "+it.getLong("revision")+" · "+it.getString("created_at")}}
                        }catch(e:Exception){error=e.message ?: "Could not load backup history"}
                    }
                },modifier=Modifier.fillMaxWidth()){Text("View backup history")}
                history.forEach{Text(it,style=MaterialTheme.typography.bodySmall)}
                OutlinedButton(enabled=!exporting,onClick={exporter.launch("Purchase-Sales-Recovery.zip")},modifier=Modifier.fillMaxWidth()){Text("Export manual backup")}
                if(exporting)LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Manual exports contain private business records. Keep them secure. Historical in-place restore is not enabled in this development version.",style=MaterialTheme.typography.bodySmall)
                if(error.isNotBlank())Text(error)
                TextButton(onClick={signOut=true}){Text("Sign out")}
            }
        },
        confirmButton={TextButton(enabled=!exporting,onClick=onDismiss){Text("Close")}})
    if(signOut)AlertDialog(onDismissRequest={signOut=false},title={Text("Sign out?")},
        text={Text("Local business records remain on this phone. Only this account can unlock them again. Pending backups resume after sign-in.")},
        confirmButton={TextButton(onClick={FirebaseAuth.getInstance().signOut();onDismiss()}){Text("Sign out")}},
        dismissButton={TextButton(onClick={signOut=false}){Text("Cancel")}})
}
