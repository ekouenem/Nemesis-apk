package com.nemesis.apk

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SftpATTRS
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileSystems
import java.nio.file.Paths
import java.util.UUID

/** Agent and Files speak SFTP to the very same directory used by the remote shell.
 * Only open/save via the UI (or a model document reader) uses a transient private cache. */
object SshVolume {
    private const val MB=1024L*1024
    private val slotId=Regex("(?:session|project)-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|Terminal|General")
    internal fun shellDirectory(slot:String):String {
        require(slotId.matches(slot));return "cd \"\$HOME\" && [ ! -L .nemesis ] && mkdir -p .nemesis && cd .nemesis && [ ! -L workspaces ] && mkdir -p workspaces && cd workspaces && [ ! -L '$slot' ] && mkdir -p '$slot' && cd '$slot'"
    }
    private fun parts(raw:String):List<String>{require(raw.length<=1200 && !raw.startsWith('/') && raw.none{it.code<32}){"Chemin Linux invalide"};return raw.split('/').filter{it.isNotEmpty()&&it!="."}.onEach{require(it!=".." && it.length<=255){"Chemin hors du workspace"}}}
    private fun literal(p:String)=p.replace("\\","\\\\").replace("*","\\*").replace("?","\\?")
    private fun attrs(s:ChannelSftp,p:String):SftpATTRS?=try{s.lstat(literal(p))}catch(e:SftpException){if(e.id==ChannelSftp.SSH_FX_NO_SUCH_FILE)null else throw e}
    private fun limited(input:InputStream,output:OutputStream,cap:Long):Long {val b=ByteArray(65536);var n=0L;while(true){val i=input.read(b);if(i<0)break;n+=i;require(n<=cap){"Fichier trop volumineux"};output.write(b,0,i)};return n}
    private fun scratch(path:String):File {val f=File(path);val base=SshBridge.transferDirectory();require(!java.nio.file.Files.isSymbolicLink(f.toPath()) && f.isFile && java.nio.file.Files.isSameFile(f.parentFile.toPath(),base.toPath())){"Tampon de transfert invalide"};return f}
    /** An installed custom skill remains on the selected SSH host, never a local workspace. */
    @JvmStatic fun installSkill(local:String,name:String):String {
        var conn:com.jcraft.jsch.Session?=null;var channel:ChannelSftp?=null
        return try{require(Regex("[A-Za-z0-9][A-Za-z0-9_.-]*").matches(name));val f=File(local).canonicalFile;require(f.name==name && f.parentFile.name.startsWith("skill-") && java.nio.file.Files.isSameFile(f.parentFile.parentFile.toPath(),SshBridge.transferDirectory().toPath()) && File(f,"SKILL.md").isFile)
            conn=SshBridge.connect();val s=conn.openChannel("sftp") as ChannelSftp;channel=s;s.connect(12_000);var dir=s.home.trimEnd('/');for(part in listOf(".nemesis","skills")){dir+="/$part";if(attrs(s,dir)==null)s.mkdir(dir);require(attrs(s,dir)?.let{it.isDir&&!it.isLink}==true)};val dest="$dir/$name";require(attrs(s,dest)==null){"Ce skill existe déjà sur SSH"};val tmp="$dir/.install-${UUID.randomUUID()}";s.mkdir(tmp)
            val staged=mutableListOf<Pair<String,Boolean>>()
            try{f.walkTopDown().drop(1).forEach{item->require(!java.nio.file.Files.isSymbolicLink(item.toPath()) && item.canonicalFile.toPath().startsWith(f.toPath()));val path=tmp+"/"+item.relativeTo(f).invariantSeparatorsPath;if(item.isDirectory){s.mkdir(path);staged.add(path to true)}else if(item.isFile){staged.add(path to false);item.inputStream().use{s.put(it,literal(path))}}};require(attrs(s,dest)==null);s.rename(literal(tmp),literal(dest))}catch(e:Exception){staged.asReversed().forEach{(p,d)->try{if(d)s.rmdir(literal(p))else s.rm(literal(p))}catch(_:Exception){}};try{s.rmdir(literal(tmp))}catch(_:Exception){};throw e}
            JSONObject().put("success",true).put("remote_path",dest).toString()
        }catch(e:Exception){JSONObject().put("success",false).put("error",e.message?:"Installation distante impossible").toString()}finally{channel?.disconnect();conn?.disconnect()}
    }
    @JvmStatic fun call(slot:String,operation:String,payload:String):String {
        var conn:com.jcraft.jsch.Session?=null;var channel:ChannelSftp?=null
        return try {
            require(slotId.matches(slot)){"Workspace SSH invalide"};val a=JSONObject(payload);conn=SshBridge.connect();conn.timeout=25_000
            val s=conn.openChannel("sftp") as ChannelSftp;channel=s;s.connect(12_000)
            var root=s.home.trimEnd('/');val make=operation in setOf("write_file","import","download_file")
            fun directoryAt(p:String,create:Boolean):Boolean {val st=attrs(s,p);if(st==null){if(!create)return false;try{s.mkdir(p)}catch(e:SftpException){if(attrs(s,p)?.isDir!=true)throw e}};val d=attrs(s,p);require(d!=null && d.isDir && !d.isLink){"Dossier Linux invalide"};return true}
            var exists=true;for(bit in listOf(".nemesis","workspaces",slot)){root+="/$bit";if(exists)exists=directoryAt(root,make)}
            val res=JSONObject().put("success",true)
            if(!exists){require(operation in setOf("list","list_dir","glob","grep")){"Workspace distant introuvable"};return res.put("files",JSONArray()).put("entries",JSONArray()).put("matches",JSONArray()).toString()}
            fun path(value:String,parent:Boolean=false):String {val pieces=parts(value);var f=root;for((i,bit) in pieces.withIndex()){f+="/$bit";if(i<pieces.lastIndex){require(directoryAt(f,parent)){"Dossier introuvable"}}else require(attrs(s,f)?.isLink!=true){"Lien symbolique interdit"}};return f}
            val relative=a.optString("path",".");val target=path(relative,make);val stat=attrs(s,target)
            fun regular(){require(stat!=null && stat.isReg && !stat.isLink){"Fichier Linux introuvable"}}
            fun read(p:String,cap:Long):ByteArray {val size=attrs(s,p)?.size?:-1;require(size in 0..cap){"Fichier trop volumineux"};return java.io.ByteArrayOutputStream().use{out->s.get(literal(p)).use{limited(it,out,cap)};out.toByteArray()}}
            when(operation){
                "list","glob","grep","list_dir"->{
                    val files=JSONArray();val matches=JSONArray();val entries=JSONArray();var visited=0;var truncated=false;var bytes=0L
                    val pattern=a.optString("pattern");if(operation=="glob"||operation=="grep")require(pattern.isNotEmpty()&&pattern.length<=300){"Motif invalide"}
                    val matcher=if(operation=="glob")FileSystems.getDefault().getPathMatcher("glob:$pattern")else null
                    val pending=java.util.ArrayDeque<Triple<String,String,SftpATTRS>>()
                    fun visit(p:String,rel:String,st:SftpATTRS,depth:Int){
                        if(truncated || st.isLink)return
                        if(++visited>4000 || depth>32){truncated=true;return}
                        if(st.isDir){s.ls(literal(p),ChannelSftp.LsEntrySelector{e->
                            if(e.filename !in listOf(".","..") && e.filename.none{it=='/'||it.code<32} && !e.attrs.isLink){val nm=e.filename;val key=if(rel.isBlank())nm else "$rel/$nm";if(operation=="list_dir"){entries.put(nm+if(e.attrs.isDir)"/" else "");if(entries.length()>=200)truncated=true}else if(nm !in setOf(".git","node_modules",".gradle","__pycache__"))pending.add(Triple("$p/$nm",key,e.attrs))};if(truncated || pending.size>=4000)ChannelSftp.LsEntrySelector.BREAK else ChannelSftp.LsEntrySelector.CONTINUE});return}
                        if(!st.isReg)return
                        when(operation){"list"->files.put(JSONObject().put("name",rel).put("size",st.size));"glob"->{if(matcher!!.matches(Paths.get(rel)) || (pattern.startsWith("**/") && FileSystems.getDefault().getPathMatcher("glob:"+pattern.drop(3)).matches(Paths.get(rel))))files.put(rel)};"grep"->{if(st.size<=1_000_000 && bytes+st.size<=12*MB){bytes+=st.size;val text=String(read(p,1_000_000),Charsets.UTF_8);if(!text.contains('\u0000'))for((i,l)in text.lineSequence().withIndex()){if(l.contains(pattern,a.optBoolean("case_insensitive"))){matches.put("$rel:${i+1}: ${l.take(1000)}");if(matches.length()>=100)break}}}else if(bytes+st.size>12*MB)truncated=true}}
                        if(files.length()>=200||matches.length()>=100)truncated=true
                    }
                    require(stat!=null){"Chemin introuvable"};visit(target,if(stat.isDir)"" else target.substringAfterLast('/'),stat,0)
                    while(pending.isNotEmpty()&&!truncated){val (p,r,st)=pending.removeFirst();visit(p,r,st,r.count{it=='/'}+1)}
                    res.put("files",files).put("matches",matches).put("entries",entries).put("truncated",truncated)
                }
                "get"->{regular();val cap=a.optLong("cap",100*MB).coerceIn(1,100*MB);require(stat!!.size<=cap){"Fichier trop volumineux"};val n=scratch(a.getString("buffer")).outputStream().use{out->s.get(literal(target)).use{limited(it,out,cap)}};require(n==stat.size){"Transfert incomplet"}}
                "import"->{val src=scratch(a.getString("buffer"));require(src.length()<=100*MB && parts(relative).size==1);val leaf=File(relative);var dest=target;var i=1;while(attrs(s,dest)!=null){require(++i<=5000);dest=root+"/"+leaf.nameWithoutExtension+" ($i)"+leaf.extension.let{if(it.isEmpty())"" else ".$it"}};val tmp="$root/.import-${UUID.randomUUID()}";try{src.inputStream().use{s.put(it,literal(tmp))};require(attrs(s,tmp)?.size==src.length());require(attrs(s,dest)==null);s.rename(literal(tmp),literal(dest));res.put("name",dest.substringAfterLast('/'))}finally{try{s.rm(literal(tmp))}catch(_:Exception){}}}
                "write_file","edit","append"->{require(target!=root && (stat==null||stat.isReg));val data=if(operation=="edit"){regular();val text=String(read(target,20*MB),Charsets.UTF_8);val old=a.getString("old_string");val pos=text.indexOf(old);require(old.isNotEmpty() && pos>=0 && text.indexOf(old,pos+1)<0){"Le texte doit correspondre exactement une fois"};text.replaceRange(pos,pos+old.length,a.getString("new_string"))}else a.getString("content");if(operation=="append")regular();data.byteInputStream().use{s.put(it,literal(target),if(operation=="append")ChannelSftp.APPEND else ChannelSftp.OVERWRITE)};res.put("path",relative)}
                "delete_file"->{regular();s.rm(literal(target));res.put("path",relative)}
                "download_file"->{require(target!=root && (stat==null||stat.isReg));val raw=a.getString("remote_path");require(raw.startsWith('/') && raw.none{it.code<32} && !raw.split('/').contains(".."));val src=if(raw.startsWith("/workspace/"))path(raw.removePrefix("/workspace/"))else raw;val st=attrs(s,src);require(st!=null && st.isReg && !st.isLink && st.size<=100*MB){"Source distante invalide ou trop volumineuse"};if(src!=target){val writer=conn.openChannel("sftp") as ChannelSftp;try{writer.connect(12_000);s.get(literal(src)).use{input->writer.put(literal(target)).use{out->require(limited(input,out,100*MB)==st.size){"Transfert incomplet"}}}}finally{writer.disconnect()}};res.put("path",relative)}
                else->error("Opération SFTP inconnue")
            };res.toString()
        }catch(e:Exception){JSONObject().put("success",false).put("error","Volume SSH : "+(e.message?:e.javaClass.simpleName).take(220)).toString()}finally{channel?.disconnect();conn?.disconnect()}
    }
}
