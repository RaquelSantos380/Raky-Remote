package com.raky.remote
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.Executors

class MainActivity:ComponentActivity(){
 private lateinit var status:TextView;private lateinit var account:TextView;private lateinit var email:EditText;private lateinit var password:EditText;private lateinit var login:Button;private lateinit var devices:LinearLayout;private lateinit var store:SecureTokenStore
 private val worker=Executors.newSingleThreadExecutor();private var token:String?=null
 private val capture=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){r->if(r.resultCode==RESULT_OK&&r.data!=null){val t=token;if(t.isNullOrBlank()){status.text="Entre na conta antes de autorizar a captura.";return@registerForActivityResult};val service=Intent(this,ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_START).putExtra("resultCode",r.resultCode).putExtra("resultData",r.data).putExtra("accessToken",t).putExtra("refreshToken",store.read());startForegroundService(service);status.text="Captura autorizada. Raky Remote está aguardando uma conexão."}else status.text="Permissão não concedida."}
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);store=SecureTokenStore(this)
 val root=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER_HORIZONTAL;setPadding(28,30,28,30);setBackgroundColor(0xFFF2F7F3.toInt())}
 val title=TextView(this).apply{text="Raky Remote";textSize=28f;gravity=Gravity.CENTER;setTextColor(0xFF20583D.toInt())}
 status=TextView(this).apply{text="Entre com a mesma conta do site para parear este celular.";textSize=15f;gravity=Gravity.CENTER;setPadding(0,16,0,16)}
 account=TextView(this).apply{gravity=Gravity.CENTER}
 email=EditText(this).apply{hint="E-mail da conta";inputType=33}
 password=EditText(this).apply{hint="Senha";inputType=129}
 login=Button(this).apply{text="Entrar e buscar dispositivos";setOnClickListener{doLogin()}}
 val reload=Button(this).apply{text="Atualizar dispositivos";setOnClickListener{loadDevices()}}
 devices=LinearLayout(this).apply{orientation=1}
 val logout=Button(this).apply{text="Sair da conta";setOnClickListener{doLogout()}}
 val cap=Button(this).apply{text="Autorizar captura da tela";setOnClickListener{val m=getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager;capture.launch(m.createScreenCaptureIntent())}}
 val acc=Button(this).apply{text="Configurar acessibilidade";setOnClickListener{startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}}
 val stop=Button(this).apply{text="Parar captura";setOnClickListener{stopService(Intent(this@MainActivity,ScreenCaptureService::class.java));status.text="Captura interrompida."}}
 listOf(title,status,account,email,password,login,reload,devices,logout,cap,acc,stop).forEach{root.addView(it)};setContentView(root);handleRemoteIntent(intent)
 store.read()?.let{saved->status.text="Restaurando sessão...";worker.execute{try{val a=SupabaseRemote.refresh(saved);store.save(a.refreshToken);token=a.accessToken;runOnUiThread{signedIn(a.email)}}catch(e:Exception){store.clear();runOnUiThread{status.text="Entre novamente: sessão expirada."}}}}
 }
 private fun doLogin(){val e=email.text.toString().trim();val p=password.text.toString();if(e.isBlank()||p.isBlank()){status.text="Digite e-mail e senha.";return};login.isEnabled=false;status.text="Conectando..."
 worker.execute{try{val a=SupabaseRemote.signIn(e,p);store.save(a.refreshToken);token=a.accessToken;runOnUiThread{login.isEnabled=true;signedIn(a.email)}}catch(x:Exception){runOnUiThread{login.isEnabled=true;status.text=x.message?:"Falha no login."}}}}
 private fun signedIn(e:String){account.text="Conta conectada: $e";email.visibility=View.GONE;password.visibility=View.GONE;login.visibility=View.GONE;loadDevices()}
 private fun showOffer(offerJson:String){if(isFinishing)return;AlertDialog.Builder(this).setTitle("Conectar Raky Remote?").setMessage("O site solicitou acesso à tela deste Android. Ao aceitar, a tela será transmitida enquanto a notificação do Raky Remote estiver ativa. Você pode interromper a qualquer momento.").setNegativeButton("Recusar"){_,_->startService(Intent(this,ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_REJECT_OFFER).putExtra("offer",offerJson));status.text="Solicitação recusada."}.setPositiveButton("Aceitar"){_,_->startService(Intent(this,ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_ACCEPT_OFFER).putExtra("offer",offerJson));status.text="Conectando e iniciando transmissão..."}.show()}
 private fun handleRemoteIntent(intent:Intent?){if(intent?.action==ScreenCaptureService.ACTION_SHOW_OFFER){val offer=intent.getStringExtra("offer");if(!offer.isNullOrBlank())showOffer(offer)}}
 override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);handleRemoteIntent(intent)}
 private fun loadDevices(){val t=token?:run{status.text="Entre na conta primeiro.";return};status.text="Buscando dispositivos pendentes..."
 worker.execute{try{val rows=SupabaseRemote.devices(t);runOnUiThread{devices.removeAllViews();if(rows.isEmpty()){devices.addView(TextView(this).apply{text="Nenhum dispositivo cadastrado. No site, toque em Adicionar dispositivo e depois atualize aqui.";gravity=Gravity.CENTER;setPadding(0,12,0,12)})}else rows.forEach{d->devices.addView(TextView(this).apply{text="${d.name} — "+when(d.status){"pending"->"Aguardando pareamento";"paired"->"Pareado";"offline"->"Offline";"revoked"->"Acesso revogado";else->d.status};textSize=16f;gravity=Gravity.CENTER;setPadding(0,8,0,8)});if(d.status=="pending")devices.addView(Button(this).apply{text="Parear ${d.name}";setOnClickListener{pair(d.id,this)}})};status.text=if(rows.any{it.status=="pending"})"Encontrei dispositivo(s) aguardando pareamento." else "Dispositivos atualizados. O aparelho pareado permanece listado."}}catch(x:Exception){runOnUiThread{status.text=x.message?:"Falha ao consultar dispositivos."}}}}
 private fun pair(id:String,b:Button){val t=token?:return;b.isEnabled=false;status.text="Confirmando pareamento...";worker.execute{try{SupabaseRemote.pair(t,id);runOnUiThread{status.text="Celular pareado! O site já reconhece este aparelho.";loadDevices()}}catch(x:Exception){runOnUiThread{b.isEnabled=true;status.text=x.message?:"Falha no pareamento."}}}}
 private fun doLogout(){stopService(Intent(this,ScreenCaptureService::class.java));val t=token;token=null;store.clear();if(t!=null)worker.execute{try{SupabaseRemote.logout(t)}catch(_:Exception){}};account.text="";email.visibility=View.VISIBLE;password.visibility=View.VISIBLE;login.visibility=View.VISIBLE;devices.removeAllViews();status.text="Você saiu da conta neste aparelho."}
 override fun onDestroy(){worker.shutdown();super.onDestroy()}
}