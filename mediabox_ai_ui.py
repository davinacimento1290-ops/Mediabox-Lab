"""Interface do MEDIABOX AI Studio e integração com a navegação do app."""

CARD = r"""
<section class="card" id="ai-studio-card">
<style>
#ai-studio-card .ai-kicker{color:#70f0e6;font-size:10px;font-weight:900;letter-spacing:2px}
#ai-studio-card .ai-panel,#ai-studio-card .ai-output{padding:13px;border:1px solid #344763;border-radius:15px;background:#0a1220;margin:12px 0}
#ai-studio-card .ai-row{display:flex;flex-wrap:wrap;gap:8px}
#ai-studio-card .ai-row>*{flex:1;min-width:120px}
#ai-studio-card .ai-api-item{display:grid;gap:7px;padding:12px;margin:9px 0;border:1px solid #344763;border-radius:13px;background:#0a1220}
#ai-studio-card .ai-api-item strong{overflow-wrap:anywhere}
#ai-studio-card .ai-api-actions{display:flex;flex-wrap:wrap;gap:7px}
#ai-studio-card .ai-api-actions button{flex:1;min-width:75px;min-height:40px;padding:7px;font-size:11px}
#ai-studio-card .ai-note{padding:11px 13px;border:1px solid #53613d;border-radius:12px;background:#202619;color:#e6e9c4;font-size:11px;line-height:1.6}
#ai-studio-card textarea{width:100%;min-height:108px;resize:vertical;padding:13px;border:1px solid #344763;border-radius:13px;background:#080e19;color:#f4f7ff;font:inherit}
#ai-studio-card .ai-output img{display:block;width:100%;max-height:560px;object-fit:contain;border-radius:12px;background:#050810}
#ai-studio-card .ai-modal[hidden]{display:none!important}
#ai-studio-card .ai-modal{position:fixed;inset:0;z-index:20000;display:grid;place-items:center;padding:12px;background:#020611ef;backdrop-filter:blur(12px)}
#ai-studio-card .ai-modal-box{width:min(560px,100%);max-height:92vh;overflow:auto;padding:17px;border:1px solid #425a7b;border-radius:19px;background:linear-gradient(145deg,#14223a,#09111f);box-shadow:0 24px 90px #000b}
#ai-studio-card .ai-modal-head{display:flex;justify-content:space-between;align-items:center;gap:12px;margin-bottom:12px}
#ai-studio-card .ai-modal-head h3{margin:0}
#ai-studio-card .ai-modal-close{width:42px;min-height:42px;padding:5px}
#ai-studio-card .ai-check{display:flex;align-items:flex-start;gap:9px;padding:11px;border:1px solid #344763;border-radius:12px;background:#0a1220;color:#d4dfef;font-size:11px;line-height:1.5}
#ai-studio-card .ai-check input{width:18px;min-height:18px;flex:0 0 18px;margin:1px 0 0}
#ai-studio-card .ai-status{min-height:22px;margin-top:11px;color:#b8c9df;font-size:12px;overflow-wrap:anywhere}
#ai-studio-card .ai-status.error{color:#ff9eaf}#ai-studio-card .ai-status.success{color:#8df0c4}
@media(max-width:560px){ #ai-studio-card .ai-modal-box{padding:14px;border-radius:16px}}
</style>
<div class="section-head"><div class="section-icon">✦</div><div><h2>MEDIABOX AI STUDIO</h2><p>Criação de imagens com APIs configuradas neste dispositivo.</p></div></div>
<div class="ai-note">As chaves ficam cifradas no Android Keystore do APK e não são enviadas ao servidor MEDIABOX. O sistema não escolhe modelos pagos automaticamente. Confirme no provedor se o modelo tem uso gratuito: limites e cobranças são definidos pelo próprio provedor.</div>
<div class="ai-panel">
 <div class="ai-row"><button type="button" class="primary" id="ai-add-api">＋ Adicionar API</button><button type="button" class="secondary" id="ai-refresh-apis">↻ Atualizar APIs</button></div>
 <div id="ai-api-list" class="results"><div class="small">Carregando APIs locais...</div></div>
</div>
<div class="field"><label for="ai-api-select">API PARA GERAR IMAGEM</label><select id="ai-api-select"><option value="">Nenhuma API cadastrada</option></select></div>
<div class="grid">
 <div class="field"><label for="ai-model">MODELO</label><input id="ai-model" maxlength="160" placeholder="Identificador exato do modelo"></div>
 <div class="field"><label for="ai-ratio">PROPORÇÃO</label><select id="ai-ratio"><option value="1:1">Quadrada · 1:1</option><option value="16:9">Paisagem · 16:9</option><option value="9:16">Retrato · 9:16</option><option value="4:3">Paisagem · 4:3</option><option value="3:2">Paisagem · 3:2</option></select></div>
</div>
<div class="field"><label for="ai-prompt">DESCREVA A IMAGEM</label><textarea id="ai-prompt" maxlength="4000" placeholder="Descreva o tema, cenário, composição, iluminação e estilo visual..."></textarea></div>
<div class="field"><label for="ai-reference">IMAGEM DE REFERÊNCIA · OPCIONAL</label><input id="ai-reference" type="file" accept="image/png,image/jpeg,image/webp"><p class="small">A compatibilidade depende do modelo. A imagem é enviada diretamente à API selecionada.</p></div>
<button type="button" class="primary" id="ai-generate">✦ Gerar imagem</button>
<div id="ai-status" class="ai-status" role="status">Adicione e teste uma API para começar.</div>
<div id="ai-output" class="ai-output" hidden>
 <img id="ai-result-image" alt="Imagem gerada pelo MEDIABOX AI STUDIO">
 <div class="ai-row" style="margin-top:10px"><button type="button" class="secondary" id="ai-save-gallery">Salvar na galeria</button><a class="primary" id="ai-download-image" href="#" download="mediabox-ai.png" style="display:grid;place-items:center;text-decoration:none;padding:12px;border-radius:13px">Baixar imagem</a></div>
</div>
<div id="ai-api-modal" class="ai-modal" hidden role="dialog" aria-modal="true" aria-labelledby="ai-api-title">
 <section class="ai-modal-box">
  <header class="ai-modal-head"><div><div class="ai-kicker">MEDIABOX · API CENTER</div><h3 id="ai-api-title">Adicionar API</h3></div><button type="button" class="secondary ai-modal-close" id="ai-api-close" aria-label="Fechar">×</button></header>
  <form id="ai-api-form">
   <input type="hidden" id="ai-api-id">
   <div class="field"><label for="ai-api-provider">TIPO DE API</label><select id="ai-api-provider"><option value="openrouter">OpenRouter</option><option value="openai_compatible">OpenAI-compatible / endpoint personalizado</option><option value="gemini">Google Gemini</option></select></div>
   <div class="field"><label for="ai-api-name">NOME</label><input id="ai-api-name" maxlength="50" placeholder="Ex.: Minha API de imagens" required></div>
   <div class="field"><label for="ai-api-base">URL BASE HTTPS</label><input id="ai-api-base" type="url" placeholder="https://..." required></div>
   <div class="field"><label for="ai-api-model">MODELO PADRÃO</label><input id="ai-api-model" maxlength="160" placeholder="Identificador exato do modelo" required></div>
   <div class="field"><label for="ai-api-key">CHAVE DE API</label><input id="ai-api-key" type="password" autocomplete="new-password" placeholder="Cole sua chave aqui"><p class="small">Ao editar, deixe vazio para manter a chave já salva.</p></div>
   <label class="ai-check"><input type="checkbox" id="ai-api-free"><span>Confirmei no painel do provedor que esta API/modelo tem uso gratuito ou cota gratuita disponível. O MEDIABOX não consegue verificar cobranças ou limites privados do provedor.</span></label>
   <div class="ai-row" style="margin-top:13px"><button type="submit" class="primary" id="ai-api-save">Salvar API neste dispositivo</button></div>
   <div id="ai-api-form-status" class="ai-status" role="status"></div>
  </form>
 </section>
</div>
</section>
"""

SCRIPT = r"""
(function iniciarMediaboxAI(){
 const root=document.getElementById("ai-studio-card");if(!root)return;
 const $=id=>document.getElementById(id),bridge=window.MediaboxNative,pending={};
 window.MediaboxAI=window.MediaboxAI||{};
 window.MediaboxAI._nativeCallback=function(id,payload){
  const callback=pending[id];if(!callback)return;delete pending[id];
  let result={};try{result=JSON.parse(payload||"{}")}catch(e){result={ok:false,erro:"Resposta nativa inválida."}}
  callback(result);
 };
 function setStatus(message,type){const el=$("ai-status");el.textContent=message;el.className="ai-status"+(type?" "+type:"")}
 function setFormStatus(message,type){const el=$("ai-api-form-status");el.textContent=message;el.className="ai-status"+(type?" "+type:"")}
 function parse(raw){try{return JSON.parse(raw||"{}")}catch(e){return {ok:false,erro:"Resposta local inválida."}}}
 function asyncCall(method,args,callback){
  if(!bridge||typeof bridge[method]!=="function"){callback({ok:false,erro:"Abra o MEDIABOX pelo APK atualizado para usar o cofre seguro."});return}
  const id="ai_"+Date.now().toString(36)+"_"+Math.random().toString(36).slice(2,9);pending[id]=callback;
  try{bridge[method].apply(bridge,args.concat([id]))}catch(e){delete pending[id];callback({ok:false,erro:"Não foi possível iniciar a operação."})}
 }
 let apis=[];
 function defaultBase(provider){return provider==="openrouter"?"https://openrouter.ai/api/v1":provider==="gemini"?"https://generativelanguage.googleapis.com":"https://api.openai.com/v1"}
 function selectedApi(){return apis.find(api=>api.id===$("ai-api-select").value)||null}
 function syncModel(){const api=selectedApi();if(api&&(!$("ai-model").value||$("ai-model").dataset.apiId!==api.id)){$("ai-model").value=api.model||"";$("ai-model").dataset.apiId=api.id}}
 function renderApis(){
  const list=$("ai-api-list"),select=$("ai-api-select");list.replaceChildren();select.replaceChildren();
  const placeholder=document.createElement("option");placeholder.value="";placeholder.textContent=apis.length?"Selecione uma API":"Nenhuma API cadastrada";select.appendChild(placeholder);
  apis.forEach(api=>{
   const option=document.createElement("option");option.value=api.id;option.textContent=api.name+" · "+api.provider;select.appendChild(option);
   const item=document.createElement("article");item.className="ai-api-item";
   const title=document.createElement("strong");title.textContent=api.name;
   const details=document.createElement("div");details.className="small";details.textContent=api.provider+" · "+api.model+" · "+api.maskedKey;
   const free=document.createElement("div");free.className="small";free.textContent=api.freeConfirmed?"Uso gratuito confirmado por você":"Geração bloqueada até confirmar o uso gratuito";
   const actions=document.createElement("div");actions.className="ai-api-actions";
   const test=document.createElement("button");test.type="button";test.className="secondary";test.textContent="Testar";test.onclick=()=>testApi(api.id);
   const edit=document.createElement("button");edit.type="button";edit.className="secondary";edit.textContent="Editar";edit.onclick=()=>openEditor(api);
   const remove=document.createElement("button");remove.type="button";remove.className="secondary";remove.textContent="Remover";remove.onclick=()=>deleteApi(api.id);
   actions.append(test,edit,remove);item.append(title,details,free,actions);list.appendChild(item);
  });
  if(!apis.length){const empty=document.createElement("div");empty.className="small";empty.textContent="Nenhuma API salva neste aparelho. Toque em Adicionar API.";list.appendChild(empty)}
  if(apis.length&&!select.value)select.value=apis[0].id;syncModel();
 }
 function refreshApis(){
  if(!bridge){$("ai-api-list").textContent="Este recurso precisa do APK MEDIABOX atualizado.";setStatus("Abra pelo APK atualizado para usar o cofre seguro de APIs.","error");return}
  const result=parse(bridge.listApis());if(!result.ok){setStatus(result.erro||"Falha ao ler as APIs.","error");return}
  apis=result.apis||[];renderApis();if(!apis.length)setStatus("Adicione uma API para começar.")
 }
 function openEditor(api){
  $("ai-api-form").reset();$("ai-api-id").value=api?api.id:"";
  $("ai-api-title").textContent=api?"Editar API":"Adicionar API";
  $("ai-api-provider").value=api?api.provider:"openrouter";
  $("ai-api-name").value=api?api.name:"";
  $("ai-api-base").value=api?api.baseUrl:defaultBase("openrouter");
  $("ai-api-model").value=api?api.model:"";$("ai-api-key").value="";
  $("ai-api-free").checked=api?!!api.freeConfirmed:false;
  setFormStatus(api?"Deixe a chave vazia para manter a chave atual.":"A chave será cifrada neste aparelho.");
  $("ai-api-modal").hidden=false;
 }
 function closeEditor(){$("ai-api-modal").hidden=true}
 function testApi(id){
  setStatus("Testando conexão com o provedor...");
  asyncCall("testApi",[id],result=>setStatus(result.mensagem||result.erro||(result.ok?"Conexão confirmada.":"Falha no teste."),result.ok?"success":"error"));
 }
 function deleteApi(id){
  if(!window.confirm("Remover esta API e a chave cifrada deste aparelho?"))return;
  const result=parse(bridge.deleteApi(id));if(!result.ok){setStatus(result.erro||"Não foi possível remover.","error");return}
  apis=apis.filter(api=>api.id!==id);renderApis();setStatus("API removida do cofre local.","success");
 }
 $("ai-add-api").addEventListener("click",()=>openEditor(null));
 $("ai-refresh-apis").addEventListener("click",refreshApis);
 $("ai-api-close").addEventListener("click",closeEditor);
 $("ai-api-modal").addEventListener("click",event=>{if(event.target===$("ai-api-modal"))closeEditor()});
 $("ai-api-provider").addEventListener("change",()=>{$("ai-api-base").value=defaultBase($("ai-api-provider").value)});
 $("ai-api-select").addEventListener("change",syncModel);
 $("ai-api-form").addEventListener("submit",event=>{
  event.preventDefault();
  const payload={id:$("ai-api-id").value,name:$("ai-api-name").value.trim(),provider:$("ai-api-provider").value,baseUrl:$("ai-api-base").value.trim(),model:$("ai-api-model").value.trim(),apiKey:$("ai-api-key").value,freeConfirmed:$("ai-api-free").checked,enabled:true};
  const result=parse(bridge.saveApi(JSON.stringify(payload)));
  if(!result.ok){setFormStatus(result.erro||"Não foi possível salvar.","error");return}
  $("ai-api-key").value="";closeEditor();refreshApis();$("ai-api-select").value=result.id;syncModel();setStatus(result.mensagem||"API salva.","success");
 });
 $("ai-generate").addEventListener("click",async()=>{
  const api=selectedApi(),prompt=$("ai-prompt").value.trim(),model=$("ai-model").value.trim();
  if(!api){setStatus("Cadastre e selecione uma API primeiro.","error");return}
  if(!api.freeConfirmed){setStatus("Modo gratuito ativo: edite a API e confirme no provedor que o modelo tem uso gratuito.","error");return}
  if(!prompt||!model){setStatus("Informe o modelo e descreva a imagem.","error");return}
  const button=$("ai-generate");button.disabled=true;$("ai-output").hidden=true;setStatus("Enviando solicitação ao provedor...");
  try{
   let referenceDataUrl="";const file=$("ai-reference").files&&$("ai-reference").files[0];
   if(file){
    if(!["image/png","image/jpeg","image/webp"].includes(file.type))throw Error("Use uma imagem PNG, JPG ou WEBP.");
    if(file.size>8*1024*1024)throw Error("A imagem de referência deve ter até 8 MB.");
    referenceDataUrl=await new Promise((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(String(reader.result||""));reader.onerror=()=>reject(Error("Não foi possível ler a imagem."));reader.readAsDataURL(file)});
   }
   const payload={apiId:api.id,prompt:prompt,model:model,aspectRatio:$("ai-ratio").value,referenceDataUrl:referenceDataUrl};
   asyncCall("generateImage",[JSON.stringify(payload)],result=>{
    button.disabled=false;if(!result.ok){setStatus(result.erro||"A geração falhou.","error");return}
    $("ai-result-image").src=result.imageDataUrl;$("ai-download-image").href=result.imageDataUrl;
    $("ai-download-image").download="mediabox-ai-"+Date.now()+".png";$("ai-output").hidden=false;
    setStatus(result.mensagem||"Imagem gerada.","success");
   });
  }catch(error){button.disabled=false;setStatus(error.message||"Falha ao preparar a imagem.","error")}
 });
 $("ai-save-gallery").addEventListener("click",()=>{
  const image=$("ai-result-image").src;if(!image||!image.startsWith("data:image/")){setStatus("Nenhuma imagem disponível.","error");return}
  const result=parse(bridge.saveImageToGallery(image,"mediabox-ai"));setStatus(result.mensagem||result.erro||(result.ok?"Imagem salva.":"Falha ao salvar."),result.ok?"success":"error");
 });
 if(!bridge){$("ai-add-api").disabled=true;$("ai-generate").disabled=true;setStatus("O AI STUDIO com cofre criptografado funciona no APK MEDIABOX atualizado.","error")}
 else refreshApis();
})();
"""

def integrate(page):
    if 'id="ai-studio-card"' in page:
        return page
    if '<p class="small legal">' not in page:
        raise RuntimeError("Não foi possível localizar a área de inserção do AI Studio.")
    page = page.replace('<p class="small legal">', CARD + '\n<p class="small legal">', 1)

    browser_anchor = ' const browser=Array.from(main.querySelectorAll(".card")).find(el=>(el.querySelector("h2")?.textContent||"").toLowerCase().includes("navegador"));'
    if browser_anchor not in page:
        raise RuntimeError("Não foi possível integrar o AI Studio à navegação.")
    page = page.replace(browser_anchor, browser_anchor + '\n const aiStudio=main.querySelector("#ai-studio-card");', 1)

    search_anchor = ' addPage("buscar","Pesquisar",[search]);'
    if search_anchor not in page:
        raise RuntimeError("A aba de pesquisa não foi localizada.")
    page = page.replace(search_anchor, search_anchor + '\n addPage("ia","AI Studio",[aiStudio]);', 1)

    nav_anchor = '<button type="button" data-bv-view="buscar"><span class="bv-nav-icon">⌕</span><span>Buscar</span></button><button type="button" data-bv-view="ferramentas">'
    nav_replacement = '<button type="button" data-bv-view="buscar"><span class="bv-nav-icon">⌕</span><span>Buscar</span></button><button type="button" data-bv-view="ia"><span class="bv-nav-icon">✦</span><span>AI Studio</span></button><button type="button" data-bv-view="ferramentas">'
    if nav_anchor not in page:
        raise RuntimeError("Não foi possível adicionar a aba AI Studio.")
    page = page.replace(nav_anchor, nav_replacement, 1)
    page = page.replace("grid-template-columns:repeat(5,minmax(0,1fr))",
                        "grid-template-columns:repeat(6,minmax(0,1fr))")

    home_anchor = '<button class="bv-home-shortcut" type="button" data-bv-go="ferramentas"><span class="bv-home-shortcut-icon">✦</span><span><strong>Ferramentas</strong><small>Mais recursos do MEDIABOX</small></span><b>›</b></button></div><div class="bv-home-footnote">'
    home_replacement = '<button class="bv-home-shortcut" type="button" data-bv-go="ferramentas"><span class="bv-home-shortcut-icon">✦</span><span><strong>Ferramentas</strong><small>Mais recursos do MEDIABOX</small></span><b>›</b></button><button class="bv-home-shortcut" type="button" data-bv-go="ia"><span class="bv-home-shortcut-icon">✦</span><span><strong>AI Studio</strong><small>Crie imagens com IA</small></span><b>›</b></button></div><div class="bv-home-footnote">'
    if home_anchor in page:
        page = page.replace(home_anchor, home_replacement, 1)

    close = '</script></body></html>'
    position = page.find(close)
    if position < 0:
        raise RuntimeError("Não foi possível anexar o controlador do AI Studio.")
    injection = '</script><script>\n' + SCRIPT + '\n</script></body></html>'
    return page[:position] + injection + page[position + len(close):]
