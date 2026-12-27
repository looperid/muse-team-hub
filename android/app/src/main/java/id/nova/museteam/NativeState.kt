package id.nova.museteam
// Penyimpanan state native v0.2.0 (adaptasi orisinal, tanpa heartbeat,
// tanpa bridge publik, tanpa ekspor cookie). State disimpan sebagai berkas
// JSON per item di filesDir/native-state/ karena tiap akun berjalan di
// proses sendiri (:akun1..:akun30) — SharedPreferences tidak aman
// multi-proses, berkas per item aman ditulis proses mana pun.
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object NativeStore {
    private fun dir(ctx: Context, sub: String): File =
        File(ctx.filesDir, "native-state/$sub").apply { mkdirs() }

    private fun safeId(id: String): String =
        id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "tanpa-id" }

    @Synchronized
    fun putItem(ctx: Context, sub: String, id: String, obj: JSONObject) {
        try {
            val target = File(dir(ctx, sub), safeId(id) + ".json")
            val tmp = File(dir(ctx, sub), safeId(id) + "." + android.os.Process.myPid() + "." + System.nanoTime() + ".tmp")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(target)) { target.writeText(obj.toString()); tmp.delete() }
        } catch (e: Exception) { /* state gagal simpan tidak boleh crash akun */ }
    }

    fun getItem(ctx: Context, sub: String, id: String): JSONObject? = try {
        val f = File(dir(ctx, sub), safeId(id) + ".json")
        if (f.exists()) JSONObject(f.readText()) else null
    } catch (e: Exception) { null }

    fun removeItem(ctx: Context, sub: String, id: String) {
        try { File(dir(ctx, sub), safeId(id) + ".json").delete() } catch (e: Exception) {}
    }

    fun listItems(ctx: Context, sub: String): List<JSONObject> = try {
        dir(ctx, sub).listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { f -> try { JSONObject(f.readText()) } catch (e: Exception) { null } }
            ?.sortedBy { it.optLong("ts") } ?: emptyList()
    } catch (e: Exception) { emptyList() }

    fun putSingleton(ctx: Context, name: String, obj: JSONObject) = putItem(ctx, "meta", name, obj)
    fun getSingleton(ctx: Context, name: String): JSONObject? = getItem(ctx, "meta", name)

    fun logDownload(ctx: Context, name: String, accountId: String, size: Long) {
        val ts = System.currentTimeMillis()
        putItem(ctx, "downloads", "$ts-${name.hashCode()}", JSONObject()
            .put("name", name).put("accountId", accountId)
            .put("ts", ts).put("size", size))
        // Jaga log tidak membengkak: simpan 200 unduhan terakhir.
        val all = listItems(ctx, "downloads")
        if (all.size > 200) all.take(all.size - 200).forEach {
            removeItem(ctx, "downloads", "${it.optLong("ts")}-${it.optString("name").hashCode()}")
        }
    }

    /** Kontrak getNativeState() untuk UI web + analitik dari log nyata. */
    fun stateJson(ctx: Context): JSONObject {
        val probes = JSONObject()
        listItems(ctx, "probes").forEach { p ->
            probes.put(p.optString("accountId"), JSONObject()
                .put("loggedIn", if (p.has("loggedIn") && !p.isNull("loggedIn"))
                    p.optBoolean("loggedIn") else JSONObject.NULL)
                .put("quotaPct", if (p.has("quotaPct") && !p.isNull("quotaPct"))
                    p.optDouble("quotaPct") else JSONObject.NULL)
                .put("quotaText", p.optString("quotaText", "belum terbaca"))
                .put("weeklyPct", if (p.has("weeklyPct") && !p.isNull("weeklyPct")) p.optDouble("weeklyPct") else JSONObject.NULL)
                .put("weeklyText", p.optString("weeklyText", ""))
                .put("redeemPct", if (p.has("redeemPct") && !p.isNull("redeemPct")) p.optDouble("redeemPct") else JSONObject.NULL)
                .put("redeemText", p.optString("redeemText", ""))
                .put("weeklyResetText", p.optString("weeklyResetText", ""))
                .put("weeklyResetAt", if (p.has("weeklyResetAt") && !p.isNull("weeklyResetAt")) p.optLong("weeklyResetAt") else JSONObject.NULL)
                .put("avatar", p.optString("avatar", ""))
                .put("plan", p.optString("plan", ""))
                .put("ts", p.optLong("ts")))
        }
        val downloads = JSONArray()
        listItems(ctx, "downloads").takeLast(100).forEach { d ->
            downloads.put(JSONObject().put("name", d.optString("name"))
                .put("accountId", d.optString("accountId"))
                .put("ts", d.optLong("ts")).put("size", d.optLong("size", -1)))
        }
        val decisions = JSONArray()
        listItems(ctx, "decisions").takeLast(100).forEach { d ->
            decisions.put(JSONObject().put("id", d.optString("id"))
                .put("accountId", d.optString("accountId"))
                .put("text", d.optString("text"))
                .put("ts", d.optLong("ts"))
                .put("status", d.optString("status", "menunggu")))
        }
        val queue = JSONArray()
        val queueItems = listItems(ctx, "queue").takeLast(100)
        queueItems.forEach { q ->
            queue.put(JSONObject().put("id", q.optString("id"))
                .put("accountId", q.optString("accountId"))
                .put("text", q.optString("text").take(500))
                .put("textLen", q.optString("text").length)
                .put("attempts", q.optInt("attempts", 0))
                .put("kind", q.optString("kind", "kirim"))
                .put("status", q.optString("status", "antre"))
                .put("ts", q.optLong("ts")))
        }
        val vpn = getSingleton(ctx, "vpn") ?: JSONObject()
            .put("state", "mati").put("detail", "VPN belum dijalankan")
        val ip = getSingleton(ctx, "ip") ?: JSONObject()
            .put("before", "").put("after", "")
        val proxies = JSONObject()
        listItems(ctx, "proxies").forEach {
            proxies.put(it.optString("accountId"), it.optString("proxyUrl"))
        }
        val schedules = JSONArray()
        listItems(ctx, "schedules").forEach { s ->
            schedules.put(JSONObject().put("id", s.optString("id"))
                .put("accountId", s.optString("accountId"))
                .put("text", s.optString("text"))
                .put("epochMs", s.optLong("epochMs"))
                .put("exact", s.optBoolean("exact")))
        }
        // Analitik P2: dihitung dari probe/log/antrean nyata tersimpan.
        val weekAgo = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        val analytics = JSONObject()
            .put("downloads7d", listItems(ctx, "downloads").count { it.optLong("ts") >= weekAgo })
            .put("sentVerified7d", queueItems.count {
                it.optLong("ts") >= weekAgo &&
                    it.optString("status").startsWith("terkirim") })
            .put("sendFailed7d", queueItems.count {
                it.optLong("ts") >= weekAgo &&
                    it.optString("status").startsWith("gagal") })
            .put("accountsProbed", probes.length())
            .put("accountsLoggedIn", listItems(ctx, "probes")
                .count { it.optBoolean("loggedIn", false) })
            .put("decisionsPending", listItems(ctx, "decisions")
                .count { it.optString("status") == "menunggu" })
        return JSONObject()
            .put("probes", probes).put("downloads", downloads)
            .put("decisions", decisions).put("queue", queue)
            .put("vpn", JSONObject().put("state", vpn.optString("state", "mati"))
                .put("detail", vpn.optString("detail", "")))
            .put("ip", JSONObject().put("before", ip.optString("before", ""))
                .put("after", ip.optString("after", "")))
            .put("proxies", proxies).put("schedules", schedules)
            .put("tokenProbe", getSingleton(ctx, "tokenProbe") ?: JSONObject())
            .put("crash", getSingleton(ctx, "crash") ?: JSONObject())
            .put("analytics", analytics)
    }
}

object Notify {
    const val CHANNEL_AKUN = "muse-team-akun"
    const val CHANNEL_JADWAL = "muse-team-jadwal"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL_AKUN,
            "Akun Muse Team", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Bangunkan akun dan status akun tim" })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_JADWAL,
            "Jadwal Kirim Muse Team", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Jadwal kirim menunggu konfirmasi Nova" })
    }

    fun post(ctx: Context, channel: String, notifId: Int, title: String,
             text: String, openIntent: Intent?) {
        ensureChannels(ctx)
        val builder = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
        if (openIntent != null) {
            builder.setContentIntent(PendingIntent.getActivity(ctx, notifId,
                openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(notifId, builder.build())
        } catch (e: SecurityException) { /* izin notifikasi belum diberikan */ }
    }
}

/** Origin yang boleh menerima izin media/geo dari panel akun. */
object OriginPolicy {
    private val allowedSuffixes = listOf(
        "muse.ai", "meta.com", "facebook.com", "google.com", "googleusercontent.com")
    fun allowed(originOrUrl: String?): Boolean {
        if (originOrUrl.isNullOrBlank()) return false
        val host = try {
            android.net.Uri.parse(originOrUrl).host?.lowercase() ?: return false
        } catch (e: Exception) { return false }
        return allowedSuffixes.any { host == it || host.endsWith(".$it") }
    }
}

/** Skrip JS yang disuntikkan ke halaman muse.ai di panel akun.
 *  Probe + deteksi kartu keputusan hanya MEMBACA DOM; kirim/keputusan
 *  hanya berjalan atas perintah eksplisit dari UI setelah konfirmasi Nova. */
object PageScripts {
    // Baca status login/kuota/avatar/plan + kartu keputusan. Tanpa kirim pesan.
    val PROBE_JS = """
(function(){
  try{
    var url=location.href;
    var bodyText=(document.body?document.body.innerText:'')||'';
    var composer=document.querySelector('textarea,[contenteditable="true"],div[role="textbox"]');
    var onLogin=/login|sign-?in|auth/i.test(url);
    var loginBtn=false;
    var btns=Array.prototype.slice.call(document.querySelectorAll('button,a'));
    btns.forEach(function(b){var t=(b.innerText||b.getAttribute('aria-label')||'').trim().toLowerCase();
      if(t==='sign in'||t==='log in'||t==='masuk'||t==='login')loginBtn=true;});
    var loggedIn=null;
    if(onLogin)loggedIn=false;
    else if(composer)loggedIn=true;
    else if(loginBtn)loggedIn=false;
    var avatar='';
    var imgs=Array.prototype.slice.call(document.querySelectorAll('img'));
    for(var i=0;i<imgs.length;i++){var im=imgs[i];
      var hint=((im.alt||'')+' '+(im.className||'')+' '+(im.src||'')).toLowerCase();
      if(/avatar|profile|user|account/.test(hint)&&im.src&&im.src.indexOf('http')===0){avatar=im.src;break;}}
    if(!avatar){for(var j=0;j<imgs.length;j++){var im2=imgs[j];
      var r=im2.getBoundingClientRect();
      if(im2.src&&im2.src.indexOf('http')===0&&r.width>=20&&r.width<=64&&
         Math.abs(r.width-r.height)<8&&r.top<160){avatar=im2.src;break;}}}
    var quotaPct=null,quotaText='belum terbaca';
    var weeklyPct=null,weeklyText='',redeemPct=null,redeemText='';
    var lines=bodyText.split('\n');
    function pctOf(line){var m=line.match(/(\d{1,3}(?:[.,]\d+)?)\s*%/);
      if(!m)return null;var v=parseFloat(m[1].replace(',','.'));
      // "sisa/remaining X%" -> pemakaian = 100-X
      if(/sisa|remaining|left/i.test(line)&&!/terpakai|used/i.test(line))v=100-v;
      return Math.max(0,Math.min(100,v));}
    for(var k=0;k<lines.length;k++){var line=lines[k];var v=pctOf(line);
      if(v==null)continue;
      if(weeklyPct==null&&/mingguan|weekly|free|gratis/i.test(line)){weeklyPct=v;weeklyText=line.trim().slice(0,120);}
      else if(redeemPct==null&&/redeem|kredit|credit|bonus|top.?up/i.test(line)){redeemPct=v;redeemText=line.trim().slice(0,120);}
      else if(quotaPct==null&&/usage|quota|kuota|limit|used|terpakai|token/i.test(line)){quotaPct=v;quotaText=line.trim().slice(0,120);}}
    if(quotaPct==null&&weeklyPct!=null){quotaPct=weeklyPct;quotaText=weeklyText;}
    var weeklyResetText='',weeklyResetAt=null;
    var monthMap={jan:0,januari:0,january:0,feb:1,februari:1,february:1,mar:2,maret:2,march:2,apr:3,april:3,mei:4,may:4,jun:5,juni:5,june:5,jul:6,juli:6,july:6,agu:7,ags:7,agustus:7,aug:7,august:7,sep:8,september:8,okt:9,oktober:9,oct:9,october:9,nov:10,november:10,des:11,desember:11,dec:11,december:11};
    function resetEpoch(text){
      var now=new Date(),low=text.toLowerCase(),m;
      var timeM=low.match(/(\d{1,2})[:.](\d{2})\s*(am|pm|wib|wita|wit)?/);
      var hh=timeM?parseInt(timeM[1],10):0,mm=timeM?parseInt(timeM[2],10):0;
      if(timeM&&timeM[3]==='pm'&&hh<12)hh+=12;
      if(timeM&&timeM[3]==='am'&&hh===12)hh=0;
      function mk(y,mo,d){var dt=new Date(y,mo,d,hh,mm,0,0);
        if(!y||y<2000){dt.setFullYear(now.getFullYear());
          if(dt.getTime()<now.getTime()-86400000)dt.setFullYear(now.getFullYear()+1);}
        return dt.getTime();}
      if(m=low.match(/(20\d{2})-(\d{1,2})-(\d{1,2})/))return mk(+m[1],+m[2]-1,+m[3]);
      if(m=low.match(/(\d{1,2})\s+([a-z]+)\s+(20\d{2})/)&&monthMap[m[2]]!=null)return mk(+m[3],monthMap[m[2]],+m[1]);
      if(m=low.match(/([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(20\d{2})/)&&monthMap[m[1]]!=null)return mk(+m[3],monthMap[m[1]],+m[2]);
      if(m=low.match(/(\d{1,2})[\/](\d{1,2})(?:[\/](20\d{2}))?/))return mk(m[3]?+m[3]:0,+m[2]-1,+m[1]);
      if(m=low.match(/(\d{1,2})\s+([a-z]+)(?!\s+20\d{2})/)&&monthMap[m[2]]!=null)return mk(0,monthMap[m[2]],+m[1]);
      if(m=low.match(/(?:in|dalam)\s+(\d+)\s*(days?|hari)/)||low.match(/(\d+)\s*(days?|hari)\s*(?:left|lagi|remaining)/))
        return now.getTime()+parseInt(m[1],10)*86400000;
      if(m=low.match(/(?:in|dalam)\s+(\d+)\s*(hours?|jam)/)||low.match(/(\d+)\s*(hours?|jam)\s*(?:left|lagi|remaining)/))
        return now.getTime()+parseInt(m[1],10)*3600000;
      if(/tomorrow|besok/.test(low)){var t=new Date(now.getFullYear(),now.getMonth(),now.getDate()+1,hh,mm);return t.getTime();}
      return null;}
    for(var r=0;r<lines.length;r++){
      var ctx=((lines[r-1]||'')+' '+(lines[r]||'')+' '+(lines[r+1]||'')).trim();
      if(!/reset|renews?|renewal|refresh(?:es)?|diperbarui|berakhir|mulai lagi/i.test(ctx))continue;
      if(!/mingguan|weekly|free|gratis|token|limit|kuota|quota|usage/i.test(ctx))continue;
      weeklyResetText=ctx.replace(/\s+/g,' ').slice(0,180);
      weeklyResetAt=resetEpoch(ctx);
      break;}

    var plan='';
    var shortEls=Array.prototype.slice.call(document.querySelectorAll('span,div,p'));
    for(var p=0;p<shortEls.length&&!plan;p++){var t2=(shortEls[p].innerText||'').trim();
      if(t2.length<=24&&/^(free|pro|plus|team|enterprise|gratis)$/i.test(t2))plan=t2;}
    var decisions=[];
    var seen={};
    btns.forEach(function(b){var t=(b.innerText||'').trim().toLowerCase();
      if(/^(allow|izinkan|approve|setujui|deny|tolak|reject|decline)/.test(t)){
        var card=b;
        for(var up=0;up<5&&card.parentElement;up++){card=card.parentElement;
          var ct=(card.innerText||'').trim();
          if(ct.length>20&&ct.length<=600)break;}
        var text=((card.innerText||'').trim().replace(/\s+/g,' ')).slice(0,400);
        if(text&&!seen[text]){seen[text]=1;decisions.push({text:text});}}});
    return JSON.stringify({loggedIn:loggedIn,quotaPct:quotaPct,quotaText:quotaText,weeklyPct:weeklyPct,weeklyText:weeklyText,redeemPct:redeemPct,redeemText:redeemText,weeklyResetText:weeklyResetText,weeklyResetAt:weeklyResetAt,
      avatar:avatar,plan:plan,url:url,decisions:decisions});
  }catch(e){return JSON.stringify({error:String(e)});}
})()
""".trimIndent()

    // Isi composer bertahap (payload transfer skill bisa 60rb char:
    // insertText sekali jalan + innerText.split berulang membebani
    // renderer sampai mati) + klik kirim + verifikasi ringan.
    fun sendJs(queueId: String, text: String): String = """
(function(){
  var qid=${org.json.JSONObject.quote(queueId)};
  var text=${org.json.JSONObject.quote(text)};
  var replied=false;
  function done(ok,detail){if(replied)return;replied=true;
    try{AndroidAccount.onSendResult(qid,ok,detail);}catch(e){}}
  try{
    var composer=document.querySelector('textarea,[contenteditable="true"],div[role="textbox"]');
    if(!composer){done(false,'composer tidak ditemukan (belum login?)');return;}
    composer.focus();
    var isField=(composer.tagName==='TEXTAREA'||composer.tagName==='INPUT');
    if(isField){
      var proto=composer.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
      var setter=Object.getOwnPropertyDescriptor(proto,'value');
      if(setter&&setter.set)setter.set.call(composer,text);else composer.value=text;
      composer.dispatchEvent(new Event('input',{bubbles:true}));
      composer.dispatchEvent(new Event('change',{bubbles:true}));
      setTimeout(clickSend,600);
    }else{
      document.execCommand('selectAll',false,null);
      var pos=0,CH=4000;
      (function chunk(){
        if(pos>=text.length){setTimeout(clickSend,600);return;}
        var part=text.slice(pos,pos+CH);pos+=part.length;
        if(!document.execCommand('insertText',false,part)){
          composer.textContent=(composer.textContent||'')+part;
          composer.dispatchEvent(new InputEvent('input',{bubbles:true,data:part}));
        }
        setTimeout(chunk,60);
      })();
    }
    function clickSend(){
      var btn=null;
      var cand=Array.prototype.slice.call(document.querySelectorAll('button'));
      for(var i=0;i<cand.length;i++){var b=cand[i];
        var label=((b.getAttribute('aria-label')||'')+' '+(b.innerText||'')).toLowerCase();
        if(!b.disabled&&/send|kirim|submit/.test(label)){btn=b;break;}}
      if(!btn){for(var j=0;j<cand.length;j++){var b2=cand[j];
        if(b2.type==='submit'&&!b2.disabled){btn=b2;break;}}}
      if(btn)btn.click();
      else composer.dispatchEvent(new KeyboardEvent('keydown',
        {key:'Enter',code:'Enter',keyCode:13,bubbles:true}));
      var snippet=text.replace(/\s+/g,' ').trim().slice(0,60);
      var tries=0;
      var timer=setInterval(function(){
        tries++;
        var composerText=(composer.value!==undefined?composer.value:composer.innerText)||'';
        if(composerText.trim()===''&&tries>=2){
          clearInterval(timer);done(true,'composer kosong sesudah klik kirim (terkirim)');
        }else if(tries%4===0&&(document.body.innerText||'').indexOf(snippet)>=0&&composerText.trim()===''){
          clearInterval(timer);done(true,'teks terverifikasi muncul di halaman');
        }else if(tries>=40){
          clearInterval(timer);
          done(false,'klik kirim dilakukan tetapi teks belum terverifikasi muncul');
        }
      },500);
    }
  }catch(e){done(false,'galat suntik JS: '+String(e));}
})()
""".trimIndent()

    // Klik tombol izinkan/tolak pada kartu yang teksnya cocok, hanya atas
    // pilihan pengguna yang diteruskan dari UI.
    fun decideJs(decisionId: String, cardText: String, allow: Boolean): String = """
(function(){
  var did=${org.json.JSONObject.quote(decisionId)};
  var cardText=${org.json.JSONObject.quote(cardText.take(120))};
  var allow=${if (allow) "true" else "false"};
  function done(ok,detail){try{AndroidAccount.onDecideResult(did,ok,detail);}catch(e){}}
  try{
    var want=allow?/^(allow|izinkan|approve|setujui)/:/^(deny|tolak|reject|decline)/;
    var btns=Array.prototype.slice.call(document.querySelectorAll('button'));
    var fallback=null;
    for(var i=0;i<btns.length;i++){var b=btns[i];
      var t=(b.innerText||'').trim().toLowerCase();
      if(!want.test(t))continue;
      if(!fallback)fallback=b;
      var card=b;
      for(var up=0;up<6&&card.parentElement;up++){card=card.parentElement;
        if((card.innerText||'').indexOf(cardText.slice(0,60))>=0){b.click();
          done(true,'tombol keputusan diklik pada kartu yang cocok');return;}}}
    if(fallback){fallback.click();
      done(true,'tombol keputusan diklik (kartu persis tidak terverifikasi)');}
    else done(false,'tombol keputusan tidak ditemukan di halaman');
  }catch(e){done(false,'galat suntik JS: '+String(e));}
})()
""".trimIndent()
}
