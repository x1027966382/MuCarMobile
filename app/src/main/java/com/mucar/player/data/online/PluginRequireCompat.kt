package com.mucar.player.data.online

/**
 * MusicFree 插件 require 兼容层：cheerio / webdav 的最小可用自研实现。
 *
 * 只借 MusicFree 插件协议约定（宿主注入 require、插件可 require 的
 * 模块名单），未复制 MusicFree（AGPL-3.0）或 cheerio/webdav 库代码：
 * HTML 解析/选择器与 WebDAV 客户端均为本文件内独立编写的 JS 子集，
 * 注入插件沙箱 bootstrap（见 MusicFreeHost）。webdav 走宿主同步
 * HTTP 层 __mfHttp（PluginStore.httpRequest，含 PROPFIND 等非标准
 * 方法与二进制 bodyBase64 通道）；凭据只进 Authorization 头，
 * 不进日志与错误信息。
 *
 * cheerio 子集：load（文档/片段）、常用选择器（标签/#id/.class/
 * 属性/后代/子代/相邻/兄弟/逗号组/:first/:eq/:nth-child/:contains/
 * :has/:not 等）、text/html/attr/prop/val/data、find/filter/each/map、
 * parent/children/siblings/next/prev/closest、class 操作与
 * append/prepend/remove/empty 等。非完整 jQuery/cheerio。
 *
 * webdav 子集：createClient + getDirectoryContents/stat/exists/
 * getFileContents/putFileContents/createDirectory/deleteFile/
 * moveFile/copyFile/getQuota/customRequest，Basic/Digest/Token 鉴权。
 */
internal object PluginRequireCompat {

    /** 注入 bootstrap 的 JS（定义 cheerioModule / webdavModule 两个变量）。 */
    val JS: String = """
  // ---- cheerio 兼容层（自研 HTML 解析 + 选择器子集）----
  var cheerioModule = (function(){
    var VOID={area:1,base:1,br:1,col:1,embed:1,hr:1,img:1,input:1,
      link:1,meta:1,param:1,source:1,track:1,wbr:1};
    var RAW={script:1,style:1,textarea:1,title:1};
    var HEAD_TAGS={title:1,meta:1,link:1,base:1};
    var ENT={amp:'&',lt:'<',gt:'>',quot:'"',apos:"'",nbsp:' ',
      copy:'©',reg:'®',hellip:'…',mdash:'—',ndash:'–',
      lsquo:'‘',rsquo:'’',ldquo:'“',rdquo:'”'};
    function decodeEnt(s){
      return String(s).replace(/&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z]+);/g,
        function(m,e){
          if(e.charAt(0)==='#'){
            var cp=e.charAt(1)==='x'||e.charAt(1)==='X'?
              parseInt(e.slice(2),16):parseInt(e.slice(1),10);
            return isNaN(cp)?m:String.fromCodePoint(cp);
          }
          return e in ENT?ENT[e]:m;
        });
    }
    function escText(s){ return String(s).replace(/&/g,'&amp;')
      .replace(/</g,'&lt;').replace(/>/g,'&gt;'); }
    function escAttr(s){ return escText(s).replace(/"/g,'&quot;'); }
    function mkNode(type,name,data){
      return {type:type,name:name||'',tagName:name||'',attribs:{},
        children:[],parent:null,data:data||''};
    }
    function appendChild(parent,node){
      node.parent=parent; parent.children.push(node); return node;
    }
    function addText(parent,text){
      if(!text) return;
      var last=parent.children[parent.children.length-1];
      if(last&&last.type==='text') last.data+=text;
      else appendChild(parent,mkNode('text','',text));
    }
    // 打开新标签时自动闭合的同级标签（li/p/tr/td 等常见省略写法）
    var AUTO_CLOSE={li:['li'],p:['p'],dt:['dt','dd'],dd:['dt','dd'],
      tr:['tr','td','th'],td:['td','th'],th:['td','th'],
      option:['option'],thead:['tbody','tfoot'],tbody:['thead','tfoot']};
    function parseFragment(html){
      var root=mkNode('root','#root');
      var stack=[root];
      var s=String(html==null?'':html);
      var i=0;
      function top(){ return stack[stack.length-1]; }
      while(i<s.length){
        var lt=s.indexOf('<',i);
        if(lt<0){ addText(top(),decodeEnt(s.slice(i))); break; }
        if(lt>i) addText(top(),decodeEnt(s.slice(i,lt)));
        if(s.substr(lt,4)==='<!--'){
          var cEnd=s.indexOf('-->',lt+4);
          var cData=cEnd<0?s.slice(lt+4):s.slice(lt+4,cEnd);
          appendChild(top(),mkNode('comment','#comment',cData));
          i=cEnd<0?s.length:cEnd+3; continue;
        }
        if(s.substr(lt,2)==='<!'||s.substr(lt,2)==='<?'){
          var dEnd=s.indexOf('>',lt);
          i=dEnd<0?s.length:dEnd+1; continue;
        }
        var gt=s.indexOf('>',lt);
        if(gt<0){ addText(top(),decodeEnt(s.slice(lt))); break; }
        var inside=s.slice(lt+1,gt);
        i=gt+1;
        if(inside.charAt(0)==='/'){
          var closeName=inside.slice(1).trim().split(/\s/)[0].toLowerCase();
          for(var k=stack.length-1;k>0;k--){
            if(stack[k].name===closeName){ stack.length=k; break; }
          }
          continue;
        }
        var selfClose=/\/\s*$/.test(inside);
        if(selfClose) inside=inside.replace(/\/\s*$/,'');
        var nameMatch=inside.match(/^([a-zA-Z][^\s/>]*)/);
        if(!nameMatch){ addText(top(),'<'+inside+'>'); continue; }
        var name=nameMatch[1].toLowerCase();
        var node=mkNode('tag',name);
        var attrSrc=inside.slice(nameMatch[0].length);
        var attrRe=/([^\s=/>]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]*)))?/g;
        var am;
        while((am=attrRe.exec(attrSrc))!==null){
          if(!am[1]) continue;
          var av=am[2]!==undefined?am[2]:(am[3]!==undefined?am[3]:
            (am[4]!==undefined?am[4]:''));
          node.attribs[am[1].toLowerCase()]=decodeEnt(av);
        }
        var closes=AUTO_CLOSE[name];
        if(closes){
          while(stack.length>1&&closes.indexOf(top().name)>=0) stack.pop();
        }
        appendChild(top(),node);
        if(VOID[name]||selfClose) continue;
        if(RAW[name]){
          var closeTag='</'+name;
          var rawEnd=s.toLowerCase().indexOf(closeTag,i);
          var raw=rawEnd<0?s.slice(i):s.slice(i,rawEnd);
          addText(node,(name==='textarea'||name==='title')?decodeEnt(raw):raw);
          if(rawEnd<0){ i=s.length; }
          else { var rawGt=s.indexOf('>',rawEnd); i=rawGt<0?s.length:rawGt+1; }
          continue;
        }
        stack.push(node);
      }
      return root;
    }
    function wrapDocument(frag){
      var htmlNode=null;
      frag.children.forEach(function(c){
        if(c.type==='tag'&&c.name==='html') htmlNode=c;
      });
      var root=mkNode('root','#root');
      if(!htmlNode){
        htmlNode=mkNode('tag','html');
        var head=mkNode('tag','head');
        var body=mkNode('tag','body');
        appendChild(htmlNode,head); appendChild(htmlNode,body);
        frag.children.slice().forEach(function(c){
          appendChild(c.type==='tag'&&HEAD_TAGS[c.name]?head:body,c);
        });
      } else {
        var hasHead=false,hasBody=false;
        htmlNode.children.forEach(function(c){
          if(c.name==='head') hasHead=true;
          if(c.name==='body') hasBody=true;
        });
        if(!hasBody){
          var newBody=mkNode('tag','body');
          htmlNode.children.slice().forEach(function(c){
            if(c.name!=='head') appendChild(newBody,c);
          });
          htmlNode.children=htmlNode.children.filter(function(c){
            return c.name==='head'; });
          appendChild(htmlNode,newBody);
        }
        if(!hasHead){
          var newHead=mkNode('tag','head');
          newHead.parent=htmlNode;
          htmlNode.children.unshift(newHead);
        }
      }
      appendChild(root,htmlNode);
      return root;
    }
    function serializeNode(node){
      if(node.type==='text'){
        var p=node.parent;
        if(p&&(p.name==='script'||p.name==='style')) return node.data;
        return escText(node.data);
      }
      if(node.type==='comment') return '<!--'+node.data+'-->';
      if(node.type==='root') return node.children.map(serializeNode).join('');
      var attrs=Object.keys(node.attribs).map(function(k){
        return ' '+k+'="'+escAttr(node.attribs[k])+'"';
      }).join('');
      if(VOID[node.name]) return '<'+node.name+attrs+'>';
      return '<'+node.name+attrs+'>'+
        node.children.map(serializeNode).join('')+'</'+node.name+'>';
    }
    function textOf(node){
      if(node.type==='text') return node.data;
      if(node.type==='comment') return '';
      return node.children.map(textOf).join('');
    }
    function descendants(node,out){
      node.children.forEach(function(c){
        if(c.type==='tag'){ out.push(c); descendants(c,out); }
      });
      return out;
    }
    function docOrder(root){
      var map=new Map(); var n=0;
      (function walk(node){ map.set(node,n++);
        node.children.forEach(walk); })(root);
      return map;
    }
    // ---- 选择器 ----
    function splitTop(s,sep){
      var out=[],depth=0,quote='',cur='';
      for(var i=0;i<s.length;i++){
        var c=s.charAt(i);
        if(quote){ cur+=c; if(c===quote) quote=''; continue; }
        if(c==='"'||c==="'"){ quote=c; cur+=c; continue; }
        if(c==='['||c==='(') depth++;
        if(c===']'||c===')') depth--;
        if(c===sep&&depth===0){ out.push(cur); cur=''; continue; }
        cur+=c;
      }
      out.push(cur); return out;
    }
    function parseSteps(group){
      // 返回 [{combinator:' '|'>'|'+'|'~'|null, compound:'...'}]
      var steps=[],cur='',depth=0,quote='',combinator=null;
      function push(){
        var c=cur.trim();
        if(c) steps.push({combinator:combinator,compound:c});
        cur='';
      }
      for(var i=0;i<group.length;i++){
        var c=group.charAt(i);
        if(quote){ cur+=c; if(c===quote) quote=''; continue; }
        if(c==='"'||c==="'"){ quote=c; cur+=c; continue; }
        if(c==='['||c==='('){ depth++; cur+=c; continue; }
        if(c===']'||c===')'){ depth--; cur+=c; continue; }
        if(depth===0&&(c==='>'||c==='+'||c==='~')){
          push(); combinator=c; continue;
        }
        if(depth===0&&/\s/.test(c)){
          if(cur.trim()){ push(); combinator=' '; }
          continue;
        }
        cur+=c;
      }
      push();
      if(steps.length) steps[0].combinator=null;
      return steps;
    }
    function parseCompound(compound){
      var spec={tag:null,id:null,classes:[],attrs:[],pseudos:[]};
      var rest=compound;
      var m=rest.match(/^(\*|[a-zA-Z][\w-]*)/);
      if(m){ spec.tag=m[1]==='*'?null:m[1].toLowerCase();
        rest=rest.slice(m[0].length); }
      while(rest.length){
        if(rest.charAt(0)==='#'){
          m=rest.match(/^#([\w-]+)/);
          if(!m) break; spec.id=m[1]; rest=rest.slice(m[0].length);
        } else if(rest.charAt(0)==='.'){
          m=rest.match(/^\.([\w-]+)/);
          if(!m) break; spec.classes.push(m[1]); rest=rest.slice(m[0].length);
        } else if(rest.charAt(0)==='['){
          var end=rest.indexOf(']');
          if(end<0) break;
          var inner=rest.slice(1,end).trim();
          var am=inner.match(/^([\w-]+)\s*(?:([~|^$*!]?=)\s*(?:"([^"]*)"|'([^']*)'|([^\s\]]+))\s*([is])?)?$/);
          if(am) spec.attrs.push({name:am[1].toLowerCase(),op:am[2]||null,
            value:am[3]!==undefined?am[3]:(am[4]!==undefined?am[4]:(am[5]||'')),
            ci:am[6]==='i'});
          rest=rest.slice(end+1);
        } else if(rest.charAt(0)===':'){
          m=rest.match(/^:([\w-]+)(?:\(([^)]*)\))?/);
          if(!m) break;
          spec.pseudos.push({name:m[1].toLowerCase(),arg:m[2]});
          rest=rest.slice(m[0].length);
        } else break;
      }
      return spec;
    }
    var POSITIONAL={first:1,last:1,eq:1,gt:1,lt:1,even:1,odd:1};
    function siblingsOf(el){
      if(!el.parent) return [el];
      return el.parent.children.filter(function(c){ return c.type==='tag'; });
    }
    function matchNth(index,arg){
      // index 为 1 起
      var a=String(arg||'').trim().toLowerCase();
      if(a==='odd') return index%2===1;
      if(a==='even') return index%2===0;
      var m=a.match(/^([+-]?\d*)n([+-]\d+)?$/);
      if(m){
        var coef=m[1]===''||m[1]==='+'?1:(m[1]==='-'?-1:parseInt(m[1],10));
        var off=m[2]?parseInt(m[2],10):0;
        if(coef===0) return index===off;
        var diff=index-off;
        return diff%coef===0&&diff/coef>=0;
      }
      return index===parseInt(a,10);
    }
    function matchCompound(el,spec,root){
      if(!el||el.type!=='tag') return false;
      if(spec.tag&&el.name!==spec.tag) return false;
      if(spec.id!==null&&el.attribs.id!==spec.id) return false;
      var classList=(el.attribs['class']||'').split(/\s+/);
      for(var i=0;i<spec.classes.length;i++){
        if(classList.indexOf(spec.classes[i])<0) return false;
      }
      for(var j=0;j<spec.attrs.length;j++){
        var at=spec.attrs[j];
        var has=at.name in el.attribs;
        if(!at.op){ if(!has) return false; continue; }
        if(!has) return false;
        var v=el.attribs[at.name],want=at.value;
        if(at.ci){ v=v.toLowerCase(); want=want.toLowerCase(); }
        var ok=true;
        if(at.op==='=') ok=v===want;
        else if(at.op==='!=') ok=v!==want;
        else if(at.op==='^=') ok=want!==''&&v.indexOf(want)===0;
        else if(at.op==='$=') ok=want!==''&&v.slice(-want.length)===want;
        else if(at.op==='*=') ok=want!==''&&v.indexOf(want)>=0;
        else if(at.op==='~=') ok=v.split(/\s+/).indexOf(want)>=0;
        else if(at.op==='|=') ok=v===want||v.indexOf(want+'-')===0;
        if(!ok) return false;
      }
      for(var k=0;k<spec.pseudos.length;k++){
        var ps=spec.pseudos[k];
        if(POSITIONAL[ps.name]) continue; // 集合级伪类在 query 里处理
        var sibs=siblingsOf(el);
        var idx=sibs.indexOf(el)+1;
        var sameTag=sibs.filter(function(x){ return x.name===el.name; });
        var tagIdx=sameTag.indexOf(el)+1;
        var okp=true;
        if(ps.name==='first-child') okp=idx===1;
        else if(ps.name==='last-child') okp=idx===sibs.length;
        else if(ps.name==='only-child') okp=sibs.length===1;
        else if(ps.name==='nth-child') okp=matchNth(idx,ps.arg);
        else if(ps.name==='nth-last-child') okp=matchNth(sibs.length-idx+1,ps.arg);
        else if(ps.name==='first-of-type') okp=tagIdx===1;
        else if(ps.name==='last-of-type') okp=tagIdx===sameTag.length;
        else if(ps.name==='nth-of-type') okp=matchNth(tagIdx,ps.arg);
        else if(ps.name==='empty') okp=el.children.length===0;
        else if(ps.name==='parent') okp=el.children.length>0;
        else if(ps.name==='contains') okp=textOf(el).indexOf(
          String(ps.arg||'').replace(/^['"]|['"]$/g,''))>=0;
        else if(ps.name==='has') okp=query([el],ps.arg,root).length>0;
        else if(ps.name==='not') okp=!matchesSelector(el,ps.arg,root);
        else if(ps.name==='checked') okp='checked' in el.attribs||
          'selected' in el.attribs;
        else if(ps.name==='selected') okp='selected' in el.attribs;
        else if(ps.name==='disabled') okp='disabled' in el.attribs;
        else if(ps.name==='enabled') okp=!('disabled' in el.attribs);
        else if(ps.name==='input') okp=['input','select','textarea','button']
          .indexOf(el.name)>=0;
        else if(ps.name==='root') okp=el.name==='html';
        else if(['text','password','checkbox','radio','file','submit',
          'button','image','reset'].indexOf(ps.name)>=0)
          okp=el.name==='input'&&(el.attribs.type||'text')===ps.name;
        else okp=false;
        if(!okp) return false;
      }
      return true;
    }
    function applyPositional(nodes,spec){
      var out=nodes;
      spec.pseudos.forEach(function(ps){
        if(ps.name==='first') out=out.slice(0,1);
        else if(ps.name==='last') out=out.slice(-1);
        else if(ps.name==='eq'){
          var n=parseInt(ps.arg,10);
          out=n<0?out.slice(n,n+1||undefined):out.slice(n,n+1);
          if(n<0) out=nodes.slice(nodes.length+n,nodes.length+n+1);
        }
        else if(ps.name==='gt') out=out.slice(parseInt(ps.arg,10)+1);
        else if(ps.name==='lt') out=out.slice(0,parseInt(ps.arg,10));
        else if(ps.name==='even') out=out.filter(function(_,i){ return i%2===0; });
        else if(ps.name==='odd') out=out.filter(function(_,i){ return i%2===1; });
      });
      return out;
    }
    function matchesSelector(el,selector,root){
      return splitTop(String(selector),',').some(function(group){
        var steps=parseSteps(group.trim());
        if(!steps.length) return false;
        // 从右往左匹配祖先链（+/~ 只校验同级前驱存在，近似）
        var node=el;
        for(var i=steps.length-1;i>=0;i--){
          var spec=parseCompound(steps[i].compound);
          if(i===steps.length-1){
            if(!matchCompound(node,spec,root)) return false;
          } else {
            var comb=steps[i+1].combinator;
            if(comb==='>'){
              node=node.parent;
              if(!node||!matchCompound(node,spec,root)) return false;
            } else if(comb==='+'){
              var sibs=siblingsOf(node);
              node=sibs[sibs.indexOf(node)-1];
              if(!node||!matchCompound(node,spec,root)) return false;
            } else if(comb==='~'){
              var sibs2=siblingsOf(node);
              var prev=sibs2.slice(0,sibs2.indexOf(node)).reverse()
                .filter(function(x){ return matchCompound(x,spec,root); })[0];
              if(!prev) return false; node=prev;
            } else {
              var anc=node.parent,found=null;
              while(anc&&anc.type==='tag'){
                if(matchCompound(anc,spec,root)){ found=anc; break; }
                anc=anc.parent;
              }
              if(!found) return false; node=found;
            }
          }
        }
        return true;
      });
    }
    function query(contexts,selector,root){
      var order=docOrder(root);
      var results=[];
      splitTop(String(selector),',').forEach(function(group){
        var steps=parseSteps(group.trim());
        var current=contexts.slice();
        steps.forEach(function(step,stepIdx){
          var spec=parseCompound(step.compound);
          var candidates=[];
          current.forEach(function(ctx){
            if(stepIdx===0||step.combinator===' '){
              descendants(ctx,[]).forEach(function(d){ candidates.push(d); });
              // 上下文本身也可能命中首段（如 $(el).find 只查后代，cheerio 同）
            } else if(step.combinator==='>'){
              ctx.children.forEach(function(c){
                if(c.type==='tag') candidates.push(c); });
            } else if(step.combinator==='+'){
              var sibs=siblingsOf(ctx);
              var nxt=sibs[sibs.indexOf(ctx)+1];
              if(nxt) candidates.push(nxt);
            } else if(step.combinator==='~'){
              var sibs2=siblingsOf(ctx);
              sibs2.slice(sibs2.indexOf(ctx)+1).forEach(function(x){
                candidates.push(x); });
            }
          });
          var seen=new Set();
          var matched=candidates.filter(function(c){
            if(seen.has(c)) return false; seen.add(c);
            return matchCompound(c,spec,root);
          });
          matched.sort(function(a,b){
            return (order.get(a)||0)-(order.get(b)||0); });
          current=applyPositional(matched,spec);
        });
        current.forEach(function(n){
          if(results.indexOf(n)<0) results.push(n); });
      });
      results.sort(function(a,b){ return (order.get(a)||0)-(order.get(b)||0); });
      return results;
    }
    // ---- Selection ----
    function Selection(nodes,root,dollar){
      this._nodes=nodes||[]; this._root=root; this._dollar=dollar;
      this.length=this._nodes.length;
      for(var i=0;i<this._nodes.length;i++) this[i]=this._nodes[i];
    }
    Selection.prototype._wrap=function(nodes){
      return new Selection(nodes,this._root,this._dollar);
    };
    Selection.prototype.get=function(i){
      if(i===undefined) return this._nodes.slice();
      return i<0?this._nodes[this._nodes.length+i]:this._nodes[i];
    };
    Selection.prototype.toArray=function(){ return this._nodes.slice(); };
    Selection.prototype.eq=function(i){
      var n=this.get(i); return this._wrap(n?[n]:[]); };
    Selection.prototype.first=function(){ return this.eq(0); };
    Selection.prototype.last=function(){ return this.eq(-1); };
    Selection.prototype.slice=function(a,b){
      return this._wrap(this._nodes.slice(a,b)); };
    Selection.prototype.each=function(fn){
      for(var i=0;i<this._nodes.length;i++){
        if(fn.call(this._nodes[i],i,this._nodes[i])===false) break;
      }
      return this;
    };
    Selection.prototype.map=function(fn){
      var out=[];
      for(var i=0;i<this._nodes.length;i++){
        var v=fn.call(this._nodes[i],i,this._nodes[i]);
        if(v!==null&&v!==undefined) out.push(v);
      }
      return this._wrap(out);
    };
    Selection.prototype.find=function(selector){
      if(typeof selector!=='string') return this._wrap([]);
      return this._wrap(query(this._nodes,selector,this._root));
    };
    Selection.prototype.filter=function(sel){
      var self=this;
      if(typeof sel==='function'){
        return this._wrap(this._nodes.filter(function(n,i){
          return sel.call(n,i,n); }));
      }
      return this._wrap(this._nodes.filter(function(n){
        return matchesSelector(n,sel,self._root); }));
    };
    Selection.prototype.not=function(sel){
      var self=this;
      if(typeof sel==='function'){
        return this._wrap(this._nodes.filter(function(n,i){
          return !sel.call(n,i,n); }));
      }
      return this._wrap(this._nodes.filter(function(n){
        return !matchesSelector(n,sel,self._root); }));
    };
    Selection.prototype.has=function(sel){
      var self=this;
      return this._wrap(this._nodes.filter(function(n){
        return query([n],sel,self._root).length>0; }));
    };
    Selection.prototype.is=function(sel){
      var self=this;
      if(typeof sel==='function'){
        return this._nodes.some(function(n,i){ return sel.call(n,i,n); });
      }
      return this._nodes.some(function(n){
        return matchesSelector(n,sel,self._root); });
    };
    Selection.prototype.children=function(sel){
      var out=[];
      this._nodes.forEach(function(n){
        n.children.forEach(function(c){
          if(c.type==='tag') out.push(c); }); });
      var wrapped=this._wrap(out);
      return sel?wrapped.filter(sel):wrapped;
    };
    Selection.prototype.parent=function(sel){
      var out=[];
      this._nodes.forEach(function(n){
        if(n.parent&&n.parent.type==='tag'&&out.indexOf(n.parent)<0)
          out.push(n.parent); });
      var wrapped=this._wrap(out);
      return sel?wrapped.filter(sel):wrapped;
    };
    Selection.prototype.parents=function(sel){
      var out=[];
      this._nodes.forEach(function(n){
        var p=n.parent;
        while(p&&p.type==='tag'){
          if(out.indexOf(p)<0) out.push(p); p=p.parent; } });
      var wrapped=this._wrap(out);
      return sel?wrapped.filter(sel):wrapped;
    };
    Selection.prototype.closest=function(sel){
      var self=this; var out=[];
      this._nodes.forEach(function(n){
        var cur=n;
        while(cur&&cur.type==='tag'){
          if(matchesSelector(cur,sel,self._root)){ out.push(cur); break; }
          cur=cur.parent;
        } });
      return this._wrap(out);
    };
    Selection.prototype.siblings=function(sel){
      var out=[];
      this._nodes.forEach(function(n){
        siblingsOf(n).forEach(function(s){
          if(s!==n&&out.indexOf(s)<0) out.push(s); }); });
      var wrapped=this._wrap(out);
      return sel?wrapped.filter(sel):wrapped;
    };
    Selection.prototype.next=function(sel){
      var out=[];
      this._nodes.forEach(function(n){
        var sibs=siblingsOf(n); var nxt=sibs[sibs.indexOf(n)+1];
        if(nxt) out.push(nxt); });
      var wrapped=this._wrap(out);
      return sel?wrapped.filter(sel):wrapped;
    };
    Selection.prototype.prev=function(sel){
      var out=[];
      this._nodes.forEach(function(n){
        var sibs=siblingsOf(n); var prv=sibs[sibs.indexOf(n)-1];
        if(prv) out.push(prv); });
      var wrapped=this._wrap(out);
      return sel?wrapped.filter(sel):wrapped;
    };
    Selection.prototype.nextAll=function(sel){
      var out=[];
      this._nodes.forEach(function(n){
        var sibs=siblingsOf(n);
        sibs.slice(sibs.indexOf(n)+1).forEach(function(s){
          if(out.indexOf(s)<0) out.push(s); }); });
      var wrapped=this._wrap(out);
      return sel?wrapped.filter(sel):wrapped;
    };
    Selection.prototype.prevAll=function(sel){
      var out=[];
      this._nodes.forEach(function(n){
        var sibs=siblingsOf(n);
        sibs.slice(0,sibs.indexOf(n)).forEach(function(s){
          if(out.indexOf(s)<0) out.push(s); }); });
      var wrapped=this._wrap(out);
      return sel?wrapped.filter(sel):wrapped;
    };
    Selection.prototype.text=function(value){
      if(value===undefined){
        return this._nodes.map(textOf).join('');
      }
      this._nodes.forEach(function(n){
        n.children=[]; addText(n,String(value)); });
      return this;
    };
    Selection.prototype.html=function(value){
      if(value===undefined){
        if(!this._nodes.length) return null;
        return this._nodes[0].children.map(serializeNode).join('');
      }
      this._nodes.forEach(function(n){
        var frag=parseFragment(String(value));
        n.children=[];
        frag.children.slice().forEach(function(c){ appendChild(n,c); });
      });
      return this;
    };
    Selection.prototype.attr=function(name,value){
      if(name&&typeof name==='object'){
        var self=this;
        Object.keys(name).forEach(function(k){ self.attr(k,name[k]); });
        return this;
      }
      var key=String(name).toLowerCase();
      if(value===undefined){
        if(!this._nodes.length) return undefined;
        return this._nodes[0].attribs[key];
      }
      this._nodes.forEach(function(n){ n.attribs[key]=String(value); });
      return this;
    };
    Selection.prototype.removeAttr=function(name){
      var key=String(name).toLowerCase();
      this._nodes.forEach(function(n){ delete n.attribs[key]; });
      return this;
    };
    Selection.prototype.prop=function(name,value){
      if(value!==undefined) return this.attr(name,value);
      if(!this._nodes.length) return undefined;
      var el=this._nodes[0];
      if(name==='tagName') return el.name.toUpperCase();
      if(name==='textContent') return textOf(el);
      if(name==='innerHTML') return el.children.map(serializeNode).join('');
      if(name==='outerHTML') return serializeNode(el);
      if(name in el.attribs) return el.attribs[name];
      return el[name];
    };
    Selection.prototype.data=function(name){
      if(!this._nodes.length) return undefined;
      var el=this._nodes[0];
      if(name===undefined){
        var out={};
        Object.keys(el.attribs).forEach(function(k){
          if(k.indexOf('data-')===0){
            out[k.slice(5).replace(/-([a-z])/g,function(_,c){
              return c.toUpperCase(); })]=el.attribs[k];
          } });
        return out;
      }
      var key='data-'+String(name).replace(/([A-Z])/g,'-$1').toLowerCase();
      return el.attribs[key];
    };
    Selection.prototype.val=function(){
      if(!this._nodes.length) return undefined;
      var el=this._nodes[0];
      if(el.name==='textarea') return textOf(el);
      if(el.name==='select'){
        var opts=descendants(el,[]).filter(function(x){
          return x.name==='option'; });
        var chosen=opts.filter(function(x){
          return 'selected' in x.attribs; })[0]||opts[0];
        if(!chosen) return undefined;
        return chosen.attribs.value!==undefined?
          chosen.attribs.value:textOf(chosen);
      }
      return el.attribs.value;
    };
    Selection.prototype.hasClass=function(cls){
      return this._nodes.some(function(n){
        return (n.attribs['class']||'').split(/\s+/).indexOf(cls)>=0; });
    };
    Selection.prototype.addClass=function(cls){
      this._nodes.forEach(function(n){
        var list=(n.attribs['class']||'').split(/\s+/).filter(Boolean);
        String(cls).split(/\s+/).forEach(function(c){
          if(c&&list.indexOf(c)<0) list.push(c); });
        n.attribs['class']=list.join(' ');
      });
      return this;
    };
    Selection.prototype.removeClass=function(cls){
      this._nodes.forEach(function(n){
        if(cls===undefined){ delete n.attribs['class']; return; }
        var drop=String(cls).split(/\s+/);
        n.attribs['class']=(n.attribs['class']||'').split(/\s+/)
          .filter(function(c){ return c&&drop.indexOf(c)<0; }).join(' ');
      });
      return this;
    };
    Selection.prototype.toggleClass=function(cls){
      var self=this;
      String(cls).split(/\s+/).forEach(function(c){
        if(!c) return;
        if(self.hasClass(c)) self.removeClass(c); else self.addClass(c);
      });
      return this;
    };
    function nodesFromContent(content){
      if(typeof content==='string'){
        return parseFragment(content).children.slice();
      }
      if(content instanceof Selection) return content._nodes.slice();
      if(Array.isArray(content)) return content.slice();
      if(content&&content.type) return [content];
      return [];
    }
    Selection.prototype.append=function(content){
      this._nodes.forEach(function(n){
        nodesFromContent(content).forEach(function(c){
          appendChild(n,c); }); });
      return this;
    };
    Selection.prototype.prepend=function(content){
      this._nodes.forEach(function(n){
        var kids=nodesFromContent(content);
        kids.forEach(function(c){ c.parent=n; });
        n.children=kids.concat(n.children);
      });
      return this;
    };
    Selection.prototype.before=function(content){
      this._nodes.forEach(function(n){
        if(!n.parent) return;
        var idx=n.parent.children.indexOf(n);
        var kids=nodesFromContent(content);
        kids.forEach(function(c){ c.parent=n.parent; });
        n.parent.children.splice.apply(n.parent.children,
          [idx,0].concat(kids));
      });
      return this;
    };
    Selection.prototype.after=function(content){
      this._nodes.forEach(function(n){
        if(!n.parent) return;
        var idx=n.parent.children.indexOf(n);
        var kids=nodesFromContent(content);
        kids.forEach(function(c){ c.parent=n.parent; });
        n.parent.children.splice.apply(n.parent.children,
          [idx+1,0].concat(kids));
      });
      return this;
    };
    Selection.prototype.remove=function(){
      this._nodes.forEach(function(n){
        if(n.parent){
          var idx=n.parent.children.indexOf(n);
          if(idx>=0) n.parent.children.splice(idx,1);
          n.parent=null;
        } });
      return this;
    };
    Selection.prototype.empty=function(){
      this._nodes.forEach(function(n){ n.children=[]; });
      return this;
    };
    Selection.prototype.clone=function(){
      function deep(node){
        var copy=mkNode(node.type,node.name,node.data);
        copy.attribs=Object.assign({},node.attribs);
        node.children.forEach(function(c){ appendChild(copy,deep(c)); });
        return copy;
      }
      return this._wrap(this._nodes.map(deep));
    };
    Selection.prototype.replaceWith=function(content){
      this.before(content); this.remove(); return this;
    };
    Selection.prototype.css=function(){ return undefined; };
    if(typeof Symbol!=='undefined'&&Symbol.iterator){
      Selection.prototype[Symbol.iterator]=function(){
        return this._nodes[Symbol.iterator](); };
    }
    function load(html,options,isDocument){
      var asDoc=isDocument!==false&&
        !(options&&options.isDocument===false);
      var frag=parseFragment(html);
      var root=asDoc?wrapDocument(frag):frag;
      function dollar(input,context){
        if(typeof input==='function'){ input(); return dollar; }
        if(input===undefined||input===null){
          return new Selection([],root,dollar); }
        if(input instanceof Selection) return input;
        if(typeof input==='string'){
          var trimmed=input.trim();
          if(trimmed.charAt(0)==='<'){
            return new Selection(
              parseFragment(trimmed).children.filter(function(c){
                return c.type==='tag'; }),root,dollar);
          }
          var contexts=[root];
          if(context!==undefined){
            contexts=dollar(context)._nodes;
          }
          return new Selection(query(contexts,input,root),root,dollar);
        }
        if(Array.isArray(input)) return new Selection(input,root,dollar);
        if(input&&input.type) return new Selection([input],root,dollar);
        return new Selection([],root,dollar);
      }
      dollar.load=load;
      dollar.root=function(){ return new Selection([root],root,dollar); };
      dollar.html=function(sel){
        if(sel===undefined) return serializeNode(root);
        return dollar(sel).map(function(_,el){
          return serializeNode(el); }).get().join('');
      };
      dollar.xml=dollar.html;
      dollar.text=function(sel){
        return sel===undefined?textOf(root):dollar(sel).text(); };
      dollar._root=root;
      return dollar;
    }
    var api={load:load};
    api.default=api;
    return api;
  })();

  // ---- webdav 兼容层（自研客户端子集，走同步 HTTP 层）----
  var webdavModule = (function(){
    var AuthType={Auto:0,Password:1,Digest:2,Token:3,None:4};
    function utf8B64(str){
      var bytes=[];
      var encoded=unescape(encodeURIComponent(String(str)));
      for(var i=0;i<encoded.length;i++) bytes.push(encoded.charCodeAt(i));
      return bytesB64(bytes);
    }
    function md5Hex(str){
      return __mfCrypto('md5',utf8B64(str),'');
    }
    function decodePath(p){
      try{ return decodeURIComponent(p); }catch(e){ return p; }
    }
    function encodePath(p){
      return String(p).split('/').map(function(seg){
        return encodeURIComponent(decodePath(seg));
      }).join('/');
    }
    function createClient(baseUrl,options){
      options=options||{};
      var base=String(baseUrl||'').replace(/\/+$/,'');
      var basePath='';
      var baseMatch=base.match(/^[a-zA-Z][a-zA-Z0-9+.-]*:\/\/[^/]+(\/.*)?$/);
      if(baseMatch&&baseMatch[1]) basePath=decodePath(baseMatch[1]);
      var username=options.username||'';
      var password=options.password||'';
      var authType=options.authType!==undefined?options.authType:AuthType.Auto;
      var extraHeaders=options.headers||{};
      function normalizePath(path){
        var p=String(path==null||path===''?'/':path);
        if(/^[a-zA-Z][a-zA-Z0-9+.-]*:\/\//.test(p)){
          var m=p.match(/^[a-zA-Z][a-zA-Z0-9+.-]*:\/\/[^/]+(\/.*)?$/);
          p=m&&m[1]?m[1]:'/';
        }
        p=decodePath(p.split('?')[0]);
        if(basePath&&p!==basePath&&p.indexOf(basePath+'/')===0){
          p=p.slice(basePath.length);
        } else if(basePath&&p===basePath){
          p='/';
        }
        if(p.charAt(0)!=='/') p='/'+p;
        return p;
      }
      function urlFor(path){
        var p=normalizePath(path);
        return base+(p==='/'?'/':encodePath(p));
      }
      function rawRequest(method,path,opts,authHeader){
        opts=opts||{};
        var headers=Object.assign({},extraHeaders,opts.headers||{});
        if(authHeader) headers['Authorization']=authHeader;
        else if(authType===AuthType.Token&&password){
          headers['Authorization']='Bearer '+password;
        } else if(username&&authType!==AuthType.Digest&&
            authType!==AuthType.None){
          headers['Authorization']='Basic '+utf8B64(username+':'+password);
        }
        return Promise.resolve(__mfHttp(JSON.stringify({url:urlFor(path),
          options:{method:method,headers:headers,
            body:opts.body||'',bodyBase64:opts.bodyBase64||'',
            timeout:opts.timeout||0}}))).then(function(raw){
          try{ return JSON.parse(raw); }
          catch(e){ return {statusCode:0,body:'',
            error:'WebDAV 响应解析失败'}; }
        });
      }
      function digestHeader(challenge,method,path){
        var params={};
        String(challenge).replace(/(\w+)=(?:"([^"]*)"|([^,]*))/g,
          function(_,k,q,v){ params[k.toLowerCase()]=(q!==undefined?q:v).trim(); });
        var uri=encodePath(normalizePath(path));
        if(basePath) uri=encodePath(basePath+normalizePath(path));
        var ha1=md5Hex(username+':'+(params.realm||'')+':'+password);
        var ha2=md5Hex(method+':'+uri);
        var cnonce=md5Hex(String(Date.now())+Math.random()).slice(0,16);
        var response;
        var header='Digest username="'+username+'", realm="'+
          (params.realm||'')+'", nonce="'+(params.nonce||'')+
          '", uri="'+uri+'"';
        if(params.qop){
          var qop=String(params.qop).split(',')[0].trim();
          response=md5Hex(ha1+':'+params.nonce+':00000001:'+cnonce+
            ':'+qop+':'+ha2);
          header+=', qop='+qop+', nc=00000001, cnonce="'+cnonce+'"';
        } else {
          response=md5Hex(ha1+':'+params.nonce+':'+ha2);
        }
        header+=', response="'+response+'"';
        if(params.opaque) header+=', opaque="'+params.opaque+'"';
        if(params.algorithm) header+=', algorithm='+params.algorithm;
        return header;
      }
      function request(method,path,opts){
        opts=opts||{};
        return rawRequest(method,path,opts,null).then(function(r0){
          var r=r0;
          var challenge=r.headers&&
            (r.headers['www-authenticate']||'');
          var second=(r.statusCode===401&&username&&password&&
              /digest/i.test(challenge)&&authType!==AuthType.None)
            ? rawRequest(method,path,opts,
                digestHeader(challenge,method,path))
            : Promise.resolve(r);
          return second.then(function(r){
          if(r.error||!r.statusCode){
            var netErr=new Error('WebDAV 网络请求失败 '+method+' '+
              normalizePath(path));
            netErr.status=0;
            throw netErr;
          }
          var ok=opts.acceptStatus?opts.acceptStatus(r.statusCode):
            (r.statusCode>=200&&r.statusCode<300);
          if(!ok){
            var err=new Error('WebDAV 请求失败 HTTP '+r.statusCode+
              ' '+method+' '+normalizePath(path));
            err.status=r.statusCode;
            err.response={status:r.statusCode,data:r.body||'',
              headers:r.headers||{}};
            throw err;
          }
          return r;
          });
        });
      }
      function xmlText(block,tag){
        var re=new RegExp('<(?:[A-Za-z0-9_-]+:)?'+tag+
          '(?:\\s[^>]*)?>([\\s\\S]*?)</(?:[A-Za-z0-9_-]+:)?'+tag+'>','i');
        var m=block.match(re);
        if(!m) return '';
        return he.decode(m[1].replace(/<[^>]+>/g,'')).trim();
      }
      function parsePropfind(xml){
        var out=[];
        var re=/<(?:[A-Za-z0-9_-]+:)?response(?:\s[^>]*)?>([\s\S]*?)<\/(?:[A-Za-z0-9_-]+:)?response>/gi;
        var m;
        while((m=re.exec(String(xml||'')))!==null){
          var block=m[1];
          var href=xmlText(block,'href');
          if(!href) continue;
          var filename=normalizePath(href);
          var isDir=/<(?:[A-Za-z0-9_-]+:)?collection(?:\s[^>]*)?\/?>/i
            .test(block)||/\/$/.test(decodePath(href));
          var trimmed=filename.replace(/\/+$/,'');
          var basename=xmlText(block,'displayname')||
            trimmed.split('/').pop()||'';
          var size=parseInt(xmlText(block,'getcontentlength'),10);
          out.push({
            filename:filename,
            basename:basename,
            lastmod:xmlText(block,'getlastmodified'),
            size:isNaN(size)?0:size,
            type:isDir?'directory':'file',
            etag:xmlText(block,'getetag').replace(/^W\//,'')
              .replace(/^"|"$/g,''),
            mime:xmlText(block,'getcontenttype')||undefined
          });
        }
        return out;
      }
      var PROPFIND_BODY='<?xml version="1.0" encoding="utf-8"?>'+
        '<propfind xmlns="DAV:"><prop><displayname/>'+
        '<getcontentlength/><getcontenttype/><getlastmodified/>'+
        '<getetag/><resourcetype/></prop></propfind>';
      function propfind(path,depth){
        return request('PROPFIND',path,{
          headers:{Depth:String(depth),
            'Content-Type':'application/xml; charset=utf-8'},
          body:PROPFIND_BODY,
          acceptStatus:function(s){ return s===207||(s>=200&&s<300); }
        });
      }
      var client={};
      client.getDirectoryContents=function(path,opts){
        opts=opts||{};
        return propfind(path||'/',opts.deep?'infinity':1).then(function(r){
          var self=normalizePath(path||'/').replace(/\/+$/,'')||'/';
          var items=parsePropfind(r.body).filter(function(item){
            var name=item.filename.replace(/\/+$/,'')||'/';
            return name!==self;
          });
          if(opts.glob){
            var pattern=String(opts.glob).replace(/[.+^$()|[\]\\{}]/g,'\\$&')
              .replace(/\*/g,'.*').replace(/\?/g,'.');
            var gre=new RegExp('^'+pattern+'$');
            items=items.filter(function(item){
              return gre.test(item.basename); });
          }
          return opts.details?
            {data:items,headers:r.headers||{},status:r.statusCode}:items;
        });
      };
      client.stat=function(path,opts){
        opts=opts||{};
        return propfind(path,0).then(function(r){
          var items=parsePropfind(r.body);
          if(!items.length){
            var err=new Error('WebDAV 文件不存在 '+normalizePath(path));
            err.status=404; throw err;
          }
          return opts.details?
            {data:items[0],headers:r.headers||{},status:r.statusCode}:
            items[0];
        });
      };
      client.exists=function(path){
        return client.stat(path).then(function(){ return true; },
          function(err){
            if(err&&err.status===404) return false;
            throw err;
          });
      };
      client.getFileContents=function(path,opts){
        opts=opts||{};
        return request('GET',path,{}).then(function(r){
          if(opts.format==='text') return r.body||'';
          var bytes=b64Bytes(r.bodyBase64||'');
          var buf=new ArrayBuffer(bytes.length);
          new Uint8Array(buf).set(bytes);
          return buf;
        });
      };
      client.putFileContents=function(path,data,opts){
        opts=opts||{};
        function doPut(){
          var body='',bodyBase64='';
          if(typeof data==='string') body=data;
          else if(data instanceof ArrayBuffer){
            bodyBase64=bytesB64(Array.from(new Uint8Array(data)));
          } else if(ArrayBuffer.isView(data)){
            bodyBase64=bytesB64(Array.from(
              new Uint8Array(data.buffer,data.byteOffset,data.byteLength)));
          } else if(data&&data._bytes){
            bodyBase64=bytesB64(data._bytes);
          } else if(data!==undefined&&data!==null){
            body=JSON.stringify(data);
          }
          return request('PUT',path,{body:body,bodyBase64:bodyBase64})
            .then(function(){ return true; });
        }
        if(opts.overwrite===false){
          return client.exists(path).then(function(found){
            if(found){
              var err=new Error('WebDAV 文件已存在 '+normalizePath(path));
              err.status=412; throw err;
            }
            return doPut();
          });
        }
        return doPut();
      };
      client.createDirectory=function(path,opts){
        opts=opts||{};
        var target=normalizePath(path);
        function mkcol(p){
          return request('MKCOL',p,{
            acceptStatus:function(s){
              return (s>=200&&s<300)||s===405; }
          }).then(function(){ return true; });
        }
        if(!opts.recursive) return mkcol(target);
        var parts=target.split('/').filter(Boolean);
        var chain=Promise.resolve(true);
        var cur='';
        parts.forEach(function(part){
          cur+='/'+part;
          var p=cur;
          chain=chain.then(function(){ return mkcol(p); });
        });
        return chain;
      };
      client.deleteFile=function(path){
        return request('DELETE',path,{}).then(function(){ return true; });
      };
      function moveOrCopy(method,from,to,opts){
        opts=opts||{};
        return request(method,from,{headers:{
          Destination:urlFor(to),
          Overwrite:opts.overwrite===false?'F':'T'
        }}).then(function(){ return true; });
      }
      client.moveFile=function(from,to,opts){
        return moveOrCopy('MOVE',from,to,opts); };
      client.copyFile=function(from,to,opts){
        return moveOrCopy('COPY',from,to,opts); };
      client.getQuota=function(path){
        var body='<?xml version="1.0" encoding="utf-8"?>'+
          '<propfind xmlns="DAV:"><prop><quota-used-bytes/>'+
          '<quota-available-bytes/></prop></propfind>';
        return request('PROPFIND',path||'/',{
          headers:{Depth:'0',
            'Content-Type':'application/xml; charset=utf-8'},
          body:body,
          acceptStatus:function(s){ return s===207||(s>=200&&s<300); }
        }).then(function(r){
          var used=parseInt(xmlText(r.body,'quota-used-bytes'),10);
          var avail=parseInt(xmlText(r.body,'quota-available-bytes'),10);
          return {used:isNaN(used)?0:used,
            available:isNaN(avail)?0:avail};
        });
      };
      client.customRequest=function(path,opts){
        opts=opts||{};
        return request((opts.method||'GET').toUpperCase(),path,{
          headers:opts.headers||{},
          body:typeof opts.data==='string'?opts.data:
            (opts.data?JSON.stringify(opts.data):'')
        }).then(function(r){
          return {data:r.body||'',status:r.statusCode,
            headers:r.headers||{}};
        });
      };
      client.getFileDownloadLink=function(path){ return urlFor(path); };
      client.setHeaders=function(headers){ extraHeaders=headers||{}; };
      client.getHeaders=function(){ return extraHeaders; };
      return client;
    }
    var api={createClient:createClient,AuthType:AuthType};
    api.default=api;
    return api;
  })();
"""
}
