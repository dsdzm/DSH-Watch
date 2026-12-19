package com.dshwatch.domain.agent.exec

import com.dshwatch.data.workspace.WorkspaceStore
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import org.mozilla.javascript.*

/** A single invocation sees its own writes. Only the caller can commit them after the thread exits. */
class JsProject(val root: File, val cwd: File, val stdin: String = "") {
    val writes = linkedMapOf<File, String>()
    internal val originals = mutableMapOf<File, ByteArray?>()
    val directories = linkedSetOf<File>()
    private var bytes = 0
    private var operations = 0
    private val limit = WorkspaceStore.MAX_FILE_BYTES.toInt()
    private val current = "/" + cwd.relativeTo(root).invariantSeparatorsPath

    internal fun file(raw: String): File {
        require(raw.length <= 2048 && '\u0000' !in raw && '\\' !in raw) { "非法项目路径" }
        var f = if (raw.startsWith('/')) root else cwd
        for (part in raw.split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> { require(f != root) { "路径超出会话项目" }; f = f.parentFile!! }
                else -> {
                    f = File(f, part)
                    require(!Files.isSymbolicLink(f.toPath())) { "项目脚本不跟随符号链接" }
                }
            }
        }
        require(f.toPath().startsWith(root.toPath()) && f.canonicalFile == f) { "路径超出会话项目" }
        return f
    }

    private fun kind(f: File) = when {
        writes.containsKey(f) || f.isFile -> "file"
        f in directories || f.isDirectory -> "dir"
        else -> ""
    }

    internal fun read(f: File): String {
        writes[f]?.let { return it }
        require(f.isFile && f.length() <= limit) { "文件不存在或超过 256 KiB" }
        val data = f.inputStream().use { input ->
            val buf = ByteArray(limit + 1)
            var n = 0
            while (n < buf.size) {
                val count = input.read(buf, n, buf.size - n)
                if (count < 0) break
                n += count
            }
            require(n <= limit) { "文件超过 256 KiB" }
            if (f !in originals) originals[f] = java.security.MessageDigest.getInstance("SHA-256").apply { update(buf, 0, n) }.digest()
            buf.decodeToString(0, n, throwOnInvalidSequence = true)
        }
        return data
    }

    private fun mkdir(f: File) {
        var p = f
        while (p != root && p !in directories && !p.isDirectory) {
            require(kind(p) != "file" && directories.size < 64) { "目录冲突或超过 64 个目录" }
            directories.add(p)
            p = p.parentFile!!
        }
    }

    private fun access(action: String, path: String, value: String): String {
        require(++operations <= 4096 && !Thread.currentThread().isInterrupted) { "文件操作次数超限或已取消" }
        val f = file(path)
        return when (action) {
            "kind" -> kind(f)
            "read" -> read(f)
            "list" -> {
                require(kind(f) == "dir") { "目录不存在" }
                val names = f.list().orEmpty().toMutableSet()
                (writes.keys + directories).filter { it.parentFile == f }.forEach { names.add(it.name) }
                require(names.size <= 1000) { "目录过大" }
                buildJsonArray { names.sorted().forEach { add(it) } }.toString()
            }
            "mkdir" -> { mkdir(f); "" }
            "write" -> {
                require(f != root && kind(f) != "dir") { "不能覆盖目录" }
                val size = value.toByteArray().size
                require(size <= limit && (f in writes || writes.size < 64)) { "每个文件最多 256 KiB，每次最多写 64 个文件" }
                val next = bytes + size - (writes[f]?.toByteArray()?.size ?: 0)
                require(next <= 1024 * 1024) { "单次写入总量超过 1 MiB" }
                if (f !in originals) {
                    if (f.exists()) read(f) else originals[f] = null
                }
                mkdir(f.parentFile!!)
                writes[f] = value
                bytes = next
                ""
            }
            else -> error("未知操作")
        }
    }

    internal fun install(cx: Context, scope: ScriptableObject, entry: String) {
        val bridge = object : BaseFunction() {
            override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable, args: Array<Any?>): Any {
                val path = Context.toString(args.getOrNull(1))
                return try {
                    access(Context.toString(args[0]), path, Context.toString(args.getOrNull(2)))
                } catch (e: Exception) {
                    throw ScriptRuntime.constructError("Error", "${path.take(160)}: ${e.message?.take(180)}")
                }
            }
        }
        val init = cx.evaluateString(scope, BOOTSTRAP, "project.js", 1, null) as org.mozilla.javascript.Function
        init.call(cx, scope, scope, arrayOf(bridge, current, entry, stdin))
    }

    companion object {
        private val BOOTSTRAP = """
        (function(io, cwd, entry, stdin) {
          function norm(p) {
            var absolute = p.charAt(0)==='/', parts=[];
            p.split('/').forEach(function(x){
              if (!x || x==='.') return;
              if (x==='..' && parts.length && parts[parts.length-1]!=='..') parts.pop();
              else if (x==='..' && absolute) throw Error('路径超出项目');
              else parts.push(x);
            });
            return (absolute?'/':'') + (parts.join('/') || (absolute?'':'.'));
          }
          function join(){return norm(Array.prototype.slice.call(arguments).filter(Boolean).join('/'));}
          function resolve(){var p=cwd; for(var i=0;i<arguments.length;i++) {var x=arguments[i]; p=x.charAt(0)==='/'?x:p+'/'+x;} return norm(p);}
          function dirname(p){p=norm(p); var i=p.lastIndexOf('/'); return i<0?'.':p.slice(0,i)||'/';}
          function basename(p,s){var b=norm(p).split('/').pop(); return s && b.endsWith(s)?b.slice(0,-s.length):b;}
          var path={join:join,resolve:resolve,normalize:norm,dirname:dirname,basename:basename,sep:'/',
            isAbsolute:function(p){return p.charAt(0)==='/';},extname:function(p){var b=basename(p),i=b.lastIndexOf('.');return i>0?b.slice(i):'';}};
          function encoding(e){if(e && typeof e==='object')e=e.encoding;if(e && !/^utf-?8$/i.test(e))throw Error('仅支持 UTF-8 文本');}
          function read(p,e){encoding(e);return p===0?stdin:io('read',p);}
          function write(p,t,e){encoding(e);if(typeof t!=='string')throw Error('请写入字符串');io('write',p,t);}
          function exists(p){return !!io('kind',p);}
          function stat(p){var k=io('kind',p);if(!k)throw Error('文件不存在 '+p);return {name:basename(p),isFile:function(){return k==='file';},isDirectory:function(){return k==='dir';}};}
          var fs={readFileSync:read,writeFileSync:write,existsSync:exists,statSync:stat,
            mkdirSync:function(p){io('mkdir',p);},appendFileSync:function(p,t,e){write(p,(exists(p)?read(p):'')+t,e);},
            readdirSync:function(p,opt){var a=JSON.parse(io('list',p));return opt && opt.withFileTypes?a.map(function(n){return stat(join(p,n));}):a;}};
          function assert(v,msg){if(!v)throw Error(msg||'Assertion failed');}
          assert.ok=assert;assert.strictEqual=function(a,b,msg){assert(a===b,msg||('Expected '+b+', got '+a));};
          var cache=Object.create(null);
          function loader(base){return function(id){
            var n=id.replace(/^node:/,'');
            if(n==='fs')return fs;if(n==='path')return path;if(n==='assert'||n==='assert/strict')return assert;
            if(!/^(\.\.?\/|\/)/.test(id)) throw Error('本地仅支持 fs/path/assert 和项目相对模块。npm 依赖需完整 Node 环境: '+id);
            var p=resolve(base,id), candidates=[p,p+'.js',p+'.json',join(p,'index.js'),join(p,'index.json')];
            var file=candidates.find(function(f){return io('kind',f)==='file';});
            if(!file)throw Error('找不到模块 '+id+' (from '+base+')');
            if(cache[file])return cache[file].exports;
            var m={exports:{},filename:file};cache[file]=m;
            try {
              var src=read(file);
              if(file.endsWith('.json'))m.exports=JSON.parse(src);
              else Function('module','exports','require','__filename','__dirname',src).call(m.exports,m,m.exports,loader(dirname(file)),file,dirname(file));
              return m.exports;
            } catch(e){delete cache[file];throw Error(file+': '+e);}
          };}
          this.__filename=resolve(entry||'script.js');this.__dirname=dirname(this.__filename);
          this.require=loader(this.__dirname);this.module={exports:{},filename:this.__filename};this.exports=this.module.exports;
          this.process={cwd:function(){return cwd;},argv:['js',this.__filename].concat(args),env:{},exitCode:0};
        })
        """.trimIndent()
    }
}
