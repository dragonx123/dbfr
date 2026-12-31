/* Brain for Obsidian — talks to your brain server (brain.py serve, e.g. on your NAS).
   Plain JavaScript, no build step. Obsidian loads this file as-is. */
"use strict";
const { Plugin, ItemView, Modal, SuggestModal, PluginSettingTab, Setting, Notice, requestUrl, MarkdownRenderer, TFile } = require("obsidian");

const VIEW = "brain-chat";
const DEFAULTS = { url: "", token: "", backend: "auto", web: false };
const debounce = (fn, ms) => { let t; return (...a) => new Promise(res => { clearTimeout(t); t = setTimeout(() => res(fn(...a)), ms); }); };
// Shrink a photo before sending it to the AI (smaller and faster). Returns a data: URL.
const shrinkImage = (file, max = 1600) => new Promise((res, rej) => {
  const img = new Image(), url = URL.createObjectURL(file);
  img.onload = () => {
    const k = Math.min(1, max / Math.max(img.width, img.height)), c = document.createElement("canvas");
    c.width = Math.round(img.width * k); c.height = Math.round(img.height * k);
    c.getContext("2d").drawImage(img, 0, 0, c.width, c.height); URL.revokeObjectURL(url);
    res(c.toDataURL("image/jpeg", 0.85));
  };
  img.onerror = () => { URL.revokeObjectURL(url); rej(new Error("Can't read that picture")); };
  img.src = url;
});
const hex = n => [...crypto.getRandomValues(new Uint8Array(n))].map(x => x.toString(16).padStart(2, "0")).join("");
const newChatId = () => new Date().toISOString().slice(0, 19).replace(/[-:]/g, "").replace("T", "-") + "-" + hex(3);
const splitThink = text => {
  let think = "";
  const answer = text.replace(/<think>([\s\S]*?)(<\/think>|$)/g, (_, t) => { think += t; return ""; }).replace(/^\s+/, "");
  return { think: think.trim(), answer };
};

class BrainPlugin extends Plugin {
  async onload() {
    this.settings = Object.assign({}, DEFAULTS, await this.loadData());
    this.pins = [];  // 📌 notes kept in view for this chat
    this.chat = [];  // the current conversation (kept while Obsidian is open)
    this.chatId = null;  // its id on the NAS (every chat is kept there: "Chats")
    this.registerView(VIEW, leaf => new ChatView(leaf, this));
    this.addRibbonIcon("brain-circuit", "Brain Chat", () => this.openChat());
    this.addCommand({ id: "open-chat", name: "Open Brain Chat", callback: () => this.openChat() });
    this.addCommand({ id: "search", name: "Search by meaning", callback: () => new SearchModal(this).open() });
    this.addCommand({
      id: "similar", name: "Show notes similar to this one",
      checkCallback: checking => {
        const f = this.app.workspace.getActiveFile();
        if (!f || f.extension !== "md") return false;
        if (!checking) this.showSimilar(f);
        return true;
      },
    });
    this.addCommand({
      id: "remember", name: "Remember something (memory for your AI)",
      callback: () => new TextModal(this.app, "Remember", "A fact your AI should know, e.g. “I prefer short answers”", async text => {
        const r = await this.api("POST", "remember", { text });
        new Notice("🧠 Remembered → " + r.path);
      }).open(),
    });
    this.addCommand({ id: "status", name: "Check brain status", callback: () => this.showStatus() });
    this.addCommand({ id: "chats", name: "Open a past chat", callback: () => this.showChats() });
    this.addCommand({
      id: "history", name: "Version history of this note",
      checkCallback: checking => {
        const f = this.app.workspace.getActiveFile();
        if (!f || f.extension !== "md") return false;
        if (!checking) this.showHistory(f.path);
        return true;
      },
    });
    this.addCommand({ id: "deleted", name: "Restore a deleted note", callback: () => this.showDeleted() });
    this.addCommand({
      id: "digest", name: "Write this week's digest now",
      callback: async () => {
        new Notice("🧠 Writing your weekly digest… (the AI can take a minute)");
        try { const r = await this.api("POST", "digest", {}); this.openNote(r.path); } catch (e) { new Notice("🧠 " + e.message); }
      },
    });
    this.addCommand({
      id: "backup", name: "Back up the brain now",
      callback: async () => {
        try { const r = await this.api("POST", "backup"); new Notice("🧠 Backup saved: " + r.path.split("/").pop()); } catch (e) { new Notice("🧠 " + e.message); }
      },
    });
    this.addSettingTab(new BrainSettings(this.app, this));
    this.statusEl = this.addStatusBarItem();
    this.statusEl.addClass("brain-status");
    this.statusEl.onClickEvent(() => this.showStatus());
    this.app.workspace.onLayoutReady(() => this.refreshStatus());
    this.registerInterval(window.setInterval(() => this.refreshStatus(), 120000));
  }

  onunload() { this.app.workspace.detachLeavesOfType(VIEW); }

  async saveSettings() { await this.saveData(this.settings); this.refreshStatus(); }
  base() { return (this.settings.url || "").trim().replace(/\/+$/, ""); }
  headers() { return { "Content-Type": "application/json", Authorization: "Bearer " + (this.settings.token || "").trim() }; }

  async api(method, route, body) {
    if (!this.base()) throw new Error("Set your brain's address in Settings → Brain.");
    let r;
    try {
      r = await requestUrl({ url: `${this.base()}/api/${route}`, method, headers: this.headers(),
                             body: body === undefined ? undefined : JSON.stringify(body), throw: false });
    } catch (e) { throw new Error("Can't reach your brain at " + this.base() + ". Is the NAS on, and are you on your home network or Tailscale?"); }
    let data = {};
    try { data = r.json; } catch (e) { }
    if (r.status === 401) throw new Error("The token was refused. Check it in Settings → Brain.");
    if (r.status >= 400) throw new Error((data && data.error) || "Brain error " + r.status);
    return data;
  }

  async refreshStatus() {
    if (!this.statusEl) return;
    if (!this.base()) { this.statusEl.setText("🧠 set up"); this.statusEl.title = "Brain: add your server address in Settings → Brain"; return; }
    try {
      const info = await this.api("GET", "info");
      this.statusEl.setText("🧠 ●");
      this.statusEl.title = `Brain ${info.version}: connected` + (info.meaning ? " · meaning search on" : "");
      this.statusEl.removeClass("is-off");
    } catch (e) {
      this.statusEl.setText("🧠 ○");
      this.statusEl.title = "Brain: " + e.message;
      this.statusEl.addClass("is-off");
    }
  }

  async openChat() {
    let leaf = this.app.workspace.getLeavesOfType(VIEW)[0];
    if (!leaf) { leaf = this.app.workspace.getRightLeaf(false); await leaf.setViewState({ type: VIEW, active: true }); }
    this.app.workspace.revealLeaf(leaf);
  }

  openNote(path) {
    const file = this.app.vault.getAbstractFileByPath(path);
    if (file instanceof TFile) this.app.workspace.getLeaf(false).openFile(file);
    else this.app.workspace.openLinkText(path.replace(/\.md$/, ""), "", false);
  }

  async showSimilar(file) {
    try {
      const c = await this.api("GET", "connections?path=" + encodeURIComponent(file.path));
      new ListModal(this, `Connected to “${c.title}”`, [
        ...c.similar.slice(0, 8).map(s => ({ path: s.path, title: s.title, note: Math.round(s.score * 100) + "% similar" + (s.why?.length ? " · " + s.why.join(", ") : "") })),
        ...c.linked_from.map(p => ({ path: p, title: p.split("/").pop().replace(/\.md$/, ""), note: "links here" })),
      ]).open();
    } catch (e) { new Notice("🧠 " + e.message); }
  }

  async showHistory(path) {
    try {
      const { versions } = await this.api("GET", "history?path=" + encodeURIComponent(path));
      if (!versions.length) { new Notice("🧠 No saved versions of this note yet."); return; }
      new HistoryModal(this, path, versions).open();
    } catch (e) { new Notice("🧠 " + e.message); }
  }

  async showDeleted() {
    try {
      const { notes } = await this.api("GET", "history/deleted");
      if (!notes.length) { new Notice("🧠 Nothing has been deleted."); return; }
      new DeletedModal(this, notes).open();
    } catch (e) { new Notice("🧠 " + e.message); }
  }

  async showStatus() {
    try {
      const { checks } = await this.api("GET", "doctor");
      new StatusModal(this.app, checks).open();
    } catch (e) { new Notice("🧠 " + e.message, 8000); }
  }

  async showChats() {
    try {
      const { chats } = await this.api("GET", "chats");
      new ChatsModal(this, chats).open();
    } catch (e) { new Notice("🧠 " + e.message); }
  }

  async openChat_(id) {
    const c = await this.api("GET", "chats/one?id=" + encodeURIComponent(id));
    this.chat = c.messages.map(m => Object.assign({}, m, { tools: [] }));
    this.chatId = c.id; this.chatVer = c.updated; this.pins = c.pins || [];
    await this.openChat();
    this.app.workspace.getLeavesOfType(VIEW).forEach(l => l.view.render && l.view.render());
  }

  // Keep the conversation on the NAS so it can be reopened on any device (pictures aren't kept).
  // `job`: the answer it ends with (see chatStream).
  async storeChat(job) {
    const msgs = this.chat.filter(m => (m.content || "").trim() || (m.images || []).length || m.pics)
      .map(m => ({ role: m.role, content: m.role === "assistant" ? splitThink(m.content || "").answer : m.content,
                   pics: (m.images || []).length || m.pics || 0, via: m.via, sources: m.sources, error: m.error, cut: m.cut, speed: m.speed }));
    if (!msgs.some(m => m.role === "user")) return;
    const id = this.chatId;
    try { const r = await this.api("PUT", "chats", { id, base: this.chatVer, job, messages: msgs, backend: this.settings.backend, pins: this.pins });
      if (this.chatId !== id) return;          // another chat was opened meanwhile
      this.chatId = r.id; this.chatVer = r.updated;
      if (r.messages && !this.app.workspace.getLeavesOfType(VIEW).some(l => l.view.busy)) {      // another device added to this chat
        this.chat = r.messages.map(m => Object.assign({}, m, { tools: [] }));
        this.app.workspace.getLeavesOfType(VIEW).forEach(l => l.view.render && l.view.render());
      }
    } catch (e) { }
  }

  /* Brain Chat. Streams word by word where the platform allows it (desktop);
     otherwise (e.g. some phones) the whole answer arrives at once.
     The NAS keeps writing when the connection drops, and every event has a number: asking again with the same
     `job` gives the rest of the same answer. Never ask without it, or the AI answers (and does things) twice. */
  async chatStream(messages, onEvent, signal, more, job) {
    if (!this.chatId) this.chatId = newChatId();
    const ask = JSON.stringify({ job, base: this.chatVer, messages, backend: this.settings.backend, web: !!(this.settings.web && this.webOk), teach: !!this.settings.teach, id: this.chatId, continue: !!more, pins: this.pins });
    let got = 0, over = false, heard = false;
    const body = () => got ? JSON.stringify({ job, from: got }) : ask;
    const handleText = text => {
      for (const block of text.split("\n\n")) {
        const line = block.trim();
        if (!line.startsWith("data:")) continue;
        let ev; try { ev = JSON.parse(line.slice(5)); } catch (e) { continue; }
        heard = true;
        if (ev.n) { if (ev.n <= got) continue; got = ev.n; }
        if (ev.type === "end") { over = true; continue; }
        onEvent(ev);
      }
    };
    const stop = () => { this.api("POST", "chat/stop", { job }).catch(() => { }); };
    if (signal) signal.addEventListener("abort", stop);
    const stopped = () => { if (signal && signal.aborted) { const e = new Error("Stopped"); e.name = "AbortError"; throw e; } };
    const final = m => Object.assign(new Error(m), { final: true });
    const check = (status, error) => {
      if (status === 401) throw final("The token was refused. Check it in Settings → Brain.");
      if (status >= 400) throw final(error || "Brain error " + status);
    };
    try {
      try {
        const r = await fetch(`${this.base()}/api/chat`, { method: "POST", headers: this.headers(), body: body(), signal });
        check(r.status, r.ok ? "" : (await r.json().catch(() => ({}))).error);
        const reader = r.body.getReader(), dec = new TextDecoder();
        let buf = "";
        for (;;) {
          const { value, done } = await reader.read();
          if (done) break;
          buf += dec.decode(value, { stream: true });
          const cut = buf.lastIndexOf("\n\n");
          if (cut >= 0) { handleText(buf.slice(0, cut)); buf = buf.slice(cut + 2); }
        }
        handleText(buf);
        if (over || (heard && !got)) return;      // an older brain doesn't number its events
      } catch (e) {
        stopped();
        if (e.final || (heard && !got)) throw e;
      }
      // the connection dropped, or fetch is blocked (CORS / plain http on mobile): get the rest with Obsidian's request, without live streaming
      for (let n = 0; !over; n++) {
        if (n) await new Promise(r => setTimeout(r, Math.min(8000, 1000 * 2 ** n)));
        stopped();
        let r; try { r = await requestUrl({ url: `${this.base()}/api/chat`, method: "POST", headers: this.headers(), body: body(), throw: false }); }
        catch (e) { if (n < 6) continue; throw final("Lost the connection to your brain. The answer is kept in Chats when it's ready."); }
        stopped();
        let error = ""; if (r.status >= 400) try { error = r.json.error; } catch (e) { }
        check(r.status, error);
        handleText(r.text);
        if (!over && heard && !got) return;
        if (n >= 6) throw final("Lost the connection to your brain. The answer is kept in Chats when it's ready.");
      }
    } finally { if (signal) signal.removeEventListener("abort", stop); }
  }
}

/* ------------------------------------------------------------------ chat panel */
class ChatView extends ItemView {
  constructor(leaf, plugin) { super(leaf); this.plugin = plugin; this.busy = false; this.abort = null; }
  getViewType() { return VIEW; }
  getDisplayText() { return "Brain Chat"; }
  getIcon() { return "brain-circuit"; }

  async onOpen() {
    const root = this.containerEl.children[1];
    root.empty(); root.addClass("brain-chat");
    const top = root.createDiv("brain-top");
    top.createSpan({ text: "Brain Chat", cls: "brain-title" });
    this.modelSel = top.createEl("select", { cls: "dropdown brain-model", attr: { title: "Which AI answers" } });
    this.modelSel.onchange = async () => { this.plugin.settings.backend = this.modelSel.value; await this.plugin.saveSettings(); this.renderCloudNote(); };
    this.refreshModels();
    const newBtn = top.createEl("button", { text: "New", cls: "brain-small" });
    newBtn.onclick = () => { if (this.busy) this.abort && this.abort.abort(); this.plugin.chat = []; this.plugin.chatId = null; this.plugin.chatVer = 0; this.plugin.pins = []; this.render(); };
    const chatsBtn = top.createEl("button", { text: "Chats", cls: "brain-small" });
    chatsBtn.title = "Your past chats (kept on the NAS)";
    chatsBtn.onclick = () => this.plugin.showChats();
    const pinBtn = top.createEl("button", { text: "📌", cls: "brain-small", attr: { title: "Pin a note: the AI keeps it in view for this whole chat", "aria-label": "Pin a note" } });
    pinBtn.onclick = () => {
      if (this.plugin.pins.length >= 3) { new Notice("🧠 Up to 3 notes can be pinned. Unpin one first."); return; }
      new PinModal(this.plugin, path => { if (!this.plugin.pins.includes(path)) this.plugin.pins.push(path); this.renderThumbs(); if (this.plugin.chat.length) this.plugin.storeChat(); }).open();
    };
    const saveBtn = top.createEl("button", { text: "Save", cls: "brain-small" });
    saveBtn.title = "Save this conversation as a note";
    saveBtn.onclick = async () => {
      if (!this.plugin.chat.length) return;
      try { const r = await this.plugin.api("POST", "chat/save", { messages: this.plugin.chat }); new Notice("🧠 Saved → " + r.path); }
      catch (e) { new Notice("🧠 " + e.message); }
    };
    this.cloudNote = root.createDiv("brain-cloud");
    this.list = root.createDiv("brain-msgs");
    this.pics = [];
    this.thumbs = root.createDiv("brain-thumbs");
    const form = root.createEl("form", { cls: "brain-compose" });
    const picBtn = form.createEl("button", { text: "📎", cls: "brain-pic", attr: { type: "button", title: "Attach a picture" } });
    const picIn = form.createEl("input", { attr: { type: "file", accept: "image/*", multiple: "" } });
    picIn.style.display = "none";
    picBtn.onclick = () => picIn.click();
    picIn.onchange = async () => { await this.addPics([...picIn.files]); picIn.value = ""; };
    this.webBtn = form.createEl("button", { text: "🌐", cls: "brain-pic brain-web", attr: { type: "button", title: "Let the AI search the web" } });
    this.webBtn.style.display = "none";
    this.webBtn.onclick = async () => {
      this.plugin.settings.web = !this.plugin.settings.web; await this.plugin.saveSettings(); this.paintWeb();
      new Notice(this.plugin.settings.web ? "🌐 Web search on: the AI can look things up" : "Web search off: answers come from your notes only");
    };
    this.teachBtn = form.createEl("button", { text: "🎓", cls: "brain-pic brain-web", attr: { type: "button", title: "Teach mode: learn something step by step" } });
    this.teachBtn.onclick = async () => {
      this.plugin.settings.teach = !this.plugin.settings.teach; await this.plugin.saveSettings(); this.paintWeb();
      new Notice(this.plugin.settings.teach ? "🎓 Teach mode on: say what you want to learn" : "Teach mode off");
    };
    this.plugin.api("GET", "info").then(i => { this.plugin.webOk = !!i.web_search; this.paintWeb(); }).catch(() => { });
    this.input = form.createEl("textarea", { attr: { rows: "2", placeholder: "Ask your brain…" } });
    this.paintWeb();
    this.input.addEventListener("paste", e => { const fs = [...(e.clipboardData?.files || [])]; if (fs.length) { e.preventDefault(); this.addPics(fs); } });
    this.send = form.createEl("button", { text: "Send", cls: "mod-cta", attr: { type: "submit" } });
    form.onsubmit = e => { e.preventDefault(); this.busy ? this.abort && this.abort.abort() : this.ask(); };
    this.input.addEventListener("keydown", e => { if (e.key === "Enter" && !e.shiftKey && !e.isComposing) { e.preventDefault(); this.ask(); } });
    // links inside answers open notes in Obsidian
    this.registerDomEvent(this.list, "click", e => {
      const a = e.target.closest("a.internal-link, a.brain-src");
      if (!a) return;
      e.preventDefault();
      const href = a.getAttribute("data-path") || a.getAttribute("data-href") || a.getAttribute("href");
      if (href) this.plugin.openNote(/\.md$/.test(href) ? href : href + ".md");
    });
    this.render();
  }

  async refreshModels() {
    let st;
    try { st = await this.plugin.api("GET", "chat/status"); } catch (e) { st = { backends: [], claude: { models: [] } }; }
    const has = n => st.backends.some(b => b.name === n);
    const opts = [["auto", ["Auto", [...(st.conns || []).filter(c => c.auto).map(c => c.label), ...[["pc", "PC"], ["laptop", "mini PC"], ["nas", "NAS"]].filter(([n]) => has(n)).map(([, l]) => l)].join(", else ")].filter(Boolean).join(" (") + (st.backends.length || (st.conns || []).some(c => c.auto) ? ")" : "")]];
    const nas = st.backends.find(b => b.name === "nas");
    for (const [name, icon, label] of [["pc", "🖥", "PC"], ["laptop", "💻", "Mini PC"]]) {
      const c = st.backends.find(b => b.name === name); if (!c) continue;
      for (const m of c.models || []) opts.push([name + ":" + m, icon + " " + m.split("/").pop() + (has("pc") && has("laptop") ? " · " + label : "")]);
      if (!(c.models || []).length) opts.push([name, icon + " " + label + (c.up ? "" : " (off)")]);
    }
    if (nas) opts.push(["nas", "🗄 NAS · " + String(nas.model || "").split("/").pop()]);
    for (const m of st.claude?.models || []) opts.push(["claude:" + m.id, "☁️ " + m.name]);
    const cur = this.plugin.settings.backend || "auto";
    if (!opts.some(([v]) => v === cur)) opts.push([cur, cur.replace(/^\w+:/, "") + " (unavailable)"]);
    this.modelSel.empty();
    for (const [v, l] of opts) { const o = this.modelSel.createEl("option", { text: l, attr: { value: v } }); if (v === cur) o.selected = true; }
    this.renderCloudNote();
  }

  paintWeb() {
    if (!this.webBtn) return;
    this.webBtn.style.display = this.plugin.webOk ? "" : "none";
    this.webBtn.toggleClass("is-on", !!this.plugin.settings.web);
    this.webBtn.setAttr("aria-pressed", String(!!this.plugin.settings.web));
    if (this.teachBtn) {
      this.teachBtn.toggleClass("is-on", !!this.plugin.settings.teach);
      this.teachBtn.setAttr("aria-pressed", String(!!this.plugin.settings.teach));
      if (this.input) this.input.placeholder = this.plugin.settings.teach ? "What to learn?" : "Ask your brain…";
    }
  }

  renderCloudNote() {
    const cloud = (this.plugin.settings.backend || "").startsWith("claude:");
    this.cloudNote.setText(cloud ? "☁️ Claude is a cloud AI: it sees only 🌐 normal notes, never 🏠 local or 🔒 private ones." : "");
  }

  async addPics(files) {
    for (const f of files.filter(f => f.type.startsWith("image/")).slice(0, 4 - this.pics.length)) {
      try { this.pics.push(await shrinkImage(f)); } catch (e) { new Notice("🧠 " + e.message); }
    }
    this.renderThumbs();
  }

  renderThumbs() {
    this.thumbs.empty();
    for (const p of this.plugin.pins) {
      const chip = this.thumbs.createDiv({ cls: "brain-pin", attr: { title: p } });
      chip.createSpan({ text: "📌 " + p.split("/").pop().replace(/\.md$/, "") });
      chip.createEl("button", { text: "×", attr: { type: "button", "aria-label": "Unpin" } }).onclick = () => {
        this.plugin.pins = this.plugin.pins.filter(x => x !== p); this.renderThumbs(); if (this.plugin.chat.length) this.plugin.storeChat();
      };
    }
    this.pics.forEach((u, i) => {
      const t = this.thumbs.createDiv("brain-th");
      t.createEl("img", { attr: { src: u, alt: "attached picture" } });
      const x = t.createEl("button", { text: "×", attr: { type: "button", "aria-label": "Remove" } });
      x.onclick = () => { this.pics.splice(i, 1); this.renderThumbs(); };
    });
  }

  async render() {
    const msgs = this.plugin.chat;
    if (this.pinsShown !== this.plugin.pins.join()) { this.pinsShown = this.plugin.pins.join(); this.renderThumbs(); }
    this.list.empty();
    if (!msgs.length) {
      const e = this.list.createDiv("brain-empty");
      e.createEl("h4", { text: "Chat with your brain" });
      e.createEl("p", { text: "It reads your notes and memories first, using the AI on your PC or NAS." });
      for (const t of ["What do you know about me?", "What should I focus on today?", "Summarise my recent notes"]) {
        const b = e.createEl("button", { text: t, cls: "brain-suggest" });
        b.onclick = () => { this.input.value = t; this.ask(); };
      }
      return;
    }
    for (let i = 0; i < msgs.length; i++) {
      const m = msgs[i];
      const row = this.list.createDiv("brain-msg " + (m.role === "user" ? "is-user" : "is-ai"));
      if (m.role === "user") {
        const bub = row.createDiv({ cls: "brain-bubble" });
        if (m.images?.length) { const ps = bub.createDiv("brain-pics"); m.images.forEach(u => ps.createEl("img", { attr: { src: u, alt: "" } })); }
        else if (m.pics) bub.createDiv({ cls: "brain-pics", text: `🖼 ${m.pics} picture${m.pics > 1 ? "s" : ""}` });
        bub.createSpan({ text: m.content });
        if (!this.busy && i === msgs.length - 2) this.actions(row, [["✏️ Edit", "Edit this message and ask again", () => this.editLast()]]);
        continue;
      }
      if (m.via) row.createDiv({ cls: "brain-via", text: m.via });
      for (const t of m.tools || []) row.createDiv({ cls: "brain-tool", text: t });
      const { think, answer } = splitThink(m.content || "");
      const th = (m.think || "") + think;
      if (th) { const d = row.createEl("details", { cls: "brain-think" }); d.createEl("summary", { text: "Thinking…" }); d.createDiv({ text: th }); }
      const md = row.createDiv("brain-md");
      if (answer) {
        if (MarkdownRenderer.render) await MarkdownRenderer.render(this.app, answer, md, "", this);
        else await MarkdownRenderer.renderMarkdown(answer, md, "", this);
      }
      if (this.busy && i === msgs.length - 1) md.addClass("is-live");
      if (m.error) row.createDiv({ cls: "brain-error", text: m.error });
      if (m.sources && m.sources.length) {
        const s = row.createDiv("brain-sources");
        for (const src of m.sources) s.createEl("a", { text: "📄 " + src.title, cls: "brain-src", attr: { "data-path": src.path, href: "#" } });
      }
      if (m.speed) row.createDiv({ cls: "brain-tool", text: `⚡ ${m.speed.tps ? Math.round(m.speed.tps) + " tokens/s · " : ""}started in ${m.speed.first} s` });
      if (m.cut && !(this.busy && i === msgs.length - 1)) row.createDiv({ cls: "brain-tool", text: "✂️ The answer was cut off: the AI ran out of room." });
      if (!this.busy) {
        const last = i === msgs.length - 1 && i > 0;
        this.actions(row, [
          last && m.cut && ["▶ Continue", "Carry on with this answer", () => this.answer(m)],
          answer && ["📋 Copy", "Copy the answer", async () => { await navigator.clipboard.writeText(answer.trim()); new Notice("🧠 Copied"); }],
          answer && ["💾 Save", "Save this answer as a note", async () => {
            const u = msgs[i - 1];
            try { const r = await this.plugin.api("POST", "chat/save-answer", { question: u?.role === "user" ? u.content : "", answer, via: m.via, sources: m.sources }); new Notice("🧠 Saved → " + r.path + (r.local ? " (local: only your own AIs see it)" : "")); }
            catch (e) { new Notice("🧠 " + e.message); }
          }],
          last && ["🔄 Try again", "Ask again, with the AI picked at the top", () => this.retryLast()]]);
      }
    }
    if (!this.busy && msgs.length >= 2 && (this.memAsked || 0) < msgs.length && msgs[msgs.length - 1].content) {
      const b = this.list.createEl("button", { text: "💡 Remember anything from this chat?", cls: "brain-suggest" });
      b.onclick = () => this.suggestMemories(b);
    }
    this.list.scrollTop = this.list.scrollHeight;
  }

  async suggestMemories(btn) {
    btn.disabled = true; btn.setText("Thinking…");
    const msgs = this.plugin.chat;
    const sources = [...new Set(msgs.flatMap(m => (m.sources || []).map(s => s.path)))];
    try {
      const { suggestions } = await this.plugin.api("POST", "chat/memories", {
        messages: msgs.map(m => ({ role: m.role, content: m.role === "assistant" ? splitThink(m.content).answer : m.content })), sources });
      this.memAsked = msgs.length; this.render();
      if (!suggestions.length) { new Notice("🧠 Nothing new worth remembering in this chat."); return; }
      new MemoryModal(this.plugin, suggestions).open();
    } catch (e) { btn.disabled = false; btn.setText("💡 Remember anything from this chat?"); new Notice("🧠 " + e.message); }
  }

  actions(row, list) {
    const box = row.createDiv("brain-acts");
    for (const [text, title, fn] of list.filter(Boolean)) box.createEl("button", { text, attr: { title } }).onclick = fn;
  }

  lastPair() {
    const c = this.plugin.chat, user = c[c.length - 2], ai = c[c.length - 1];
    return !this.busy && user?.role === "user" && ai?.role === "assistant" ? { user, ai } : null;
  }

  // Asking again runs the tools again, so say so when the last answer saved something.
  mayRepeat(ai) {
    const writes = ["remember", "journal", "add_task", "build_wiki", "save_page", "watch_page", "video_to_note", "save_flashcards", "call_api"];
    return !(ai.did || []).some(n => writes.includes(n)) || confirm("That answer also saved or changed something. Asking again may do it twice. Go on?");
  }

  retryLast() {
    const p = this.lastPair(); if (!p) return;
    if (p.user.pics && !p.user.images) { new Notice("🧠 The picture isn't kept, so add it again and ask."); return; }
    if (!this.mayRepeat(p.ai)) return;
    this.plugin.chat.pop(); this.memAsked = 0; this.answer();
  }

  editLast() {   // back into the box: the old message goes when the new one is sent
    const p = this.lastPair(); if (!p) return;
    this.editing = p.user; this.input.value = p.user.content; this.pics = [...(p.user.images || [])]; this.renderThumbs(); this.input.focus();
    new Notice("🧠 Change your message and send it. Empty the box to leave it as it was.");
  }

  async ask() {
    const text = this.input.value.trim();
    if (this.busy) return;
    if (!text && !this.pics.length) { this.editing = null; return; }
    if (!this.plugin.base()) { new Notice("🧠 Add your brain's address and token in Settings → Brain first."); return; }
    const chat = this.plugin.chat, p = this.lastPair();
    if (this.editing && p && p.user === this.editing) {
      if (!this.mayRepeat(p.ai)) return;
      chat.splice(-2); this.memAsked = 0;
    }
    this.editing = null; this.input.value = "";
    const pics = this.pics.splice(0);
    this.renderThumbs();
    chat.push(pics.length ? { role: "user", content: text, images: pics } : { role: "user", content: text });
    await this.answer();
  }

  // Answer the last message. `more`: an answer that was cut off, to carry on with.
  async answer(more) {
    if (this.busy) return;
    const chat = this.plugin.chat;
    let ai = more, lead = false;
    if (more) {   // the last word may be half a word: drop it, the AI writes it again
      more.content = more.content.replace(/(\s)\S{1,40}$/, "$1"); more.cut = false; more.error = ""; lead = true;
    } else { ai = { role: "assistant", content: "", think: "", tools: [], did: [], sources: [] }; chat.push(ai); }
    const job = hex(12);
    this.busy = true; this.send.setText("Stop"); this.abort = new AbortController();
    let pending = false;
    const paint = () => { if (!pending) { pending = true; window.requestAnimationFrame(() => { pending = false; this.render(); }); } };
    const toolText = (name, a) => ({
      search_chats: "💬 Looked through your other chats", search_brain: `🔎 Searched your brain for “${a.query || ""}”`, read_note: `📄 Read ${a.path || "a note"}`,
      remember: `💾 Remembered: ${a.fact || ""}`, journal: "📓 Added to journal", add_task: `☑ Added task: ${a.text || ""}`,
      list_tasks: "☑ Looked at your tasks", connections: `🕸️ Looked at connections of ${a.path || ""}`, linked: `🔗 Looked at what ${a.path || "a note"} is linked to`, briefing: `📋 Gathered a briefing on ${a.topic || ""}`, use_skill: `🧰 Used the ${a.name || ""} skill`,
      web_search: `🌐 Searched the web for “${a.query || ""}”`, save_flashcards: `🃏 Saved ${(a.cards || []).length || ""} flashcards to 🎓 Study`, read_page: `📄 Read ${(String(a.url || "").match(/^\w+:\/\/([^/?#]+)/) || [, a.url || "a page"])[1]}`, get_weather: `🌦 Checked the weather${a.place ? " in " + a.place : ""}`, save_page: `💾 Saved ${a.url || "a page"}`, build_wiki: `📚 Built wiki pages from ${a.path || "a source"}`, watch_page: `👁 Watching ${a.url || "a page"}`, video_to_note: `🎬 Making notes from ${a.url || "a video"}`,
      exchange_rate: `💱 Checked ${a.base || ""} → ${a.to || ""}`, crypto_price: `₿ Checked ${a.coins || ""} prices`,
      wikipedia: `📚 Looked up “${a.query || ""}” on Wikipedia`, anime_info: `🎌 Looked up ${a.kind === "season" ? "this season's anime" : "“" + (a.query || "") + "” on MyAnimeList"}`, sun_times: `🌅 Checked sun times${a.place ? " for " + a.place : ""}${a.date ? " on " + a.date : ""}`, define_word: `📖 Looked up “${a.word || ""}”`,
      call_api: `🔌 Asked ${a.name || "an API"}${a.path ? " " + a.path : ""}`,
    }[name] || "🛠️ " + name);
    try {
      const sent = more ? chat.slice() : chat.slice(0, -1), lastIx = sent.length - 1;  // only the newest message carries its pictures
      const history = sent.map((m, i) => ({ role: m.role, content: m.role === "assistant" ? splitThink(m.content).answer : m.content,
                                             ...(i === lastIx && m.images ? { images: m.images } : {}) }));
      await this.plugin.chatStream(history, ev => {
        if (ev.type === "backend") ai.via = `${ev.label} · ${String(ev.model).split("/").pop()}`;
        else if (ev.type === "sources") ai.sources = more ? [...ai.sources || [], ...ev.items.filter(x => !(ai.sources || []).some(y => y.path === x.path))] : ev.items;
        else if (ev.type === "text") { const t = lead ? ev.text.replace(/^ +/, "") : ev.text; if (t) lead = false; ai.content += t; }
        else if (ev.type === "cut") ai.cut = true;
        else if (ev.type === "speed") ai.speed = { first: ev.first, tps: ev.tps };
        else if (ev.type === "pins_hidden") ai.tools.push(`🔒 This AI may not see your pinned ${ev.titles.map(t => `“${t}”`).join(", ")}`);
        else if (ev.type === "think") ai.think = (ai.think || "") + ev.text;
        else if (ev.type === "tool") { (ai.did = ai.did || []).push(ev.name); ai.tools.push(toolText(ev.name, ev.args || {})); }
        else if (ev.type === "trimmed") ai.tools.push(`✂️ Left out the ${ev.count} oldest message${ev.count > 1 ? "s" : ""} so this long chat fits the AI's memory`);
        else if (ev.type === "error") ai.error = ev.message;
        paint();
      }, this.abort.signal, more, job);
    } catch (e) {
      ai.error = e.name === "AbortError" ? (ai.content ? "" : "Stopped.") : e.message;
    } finally {
      this.busy = false; this.abort = null; this.send.setText("Send");
      if (!ai.content && !ai.error) ai.error = "No answer came back.";
      this.render();
      if (chat === this.plugin.chat) this.plugin.storeChat(job);
    }
  }
}

/* ------------------------------------------------------------------ past chats */
class ChatsModal extends Modal {
  constructor(plugin, chats) { super(plugin.app); this.plugin = plugin; this.chats = chats; }
  onOpen() { this.titleEl.setText("🕘 Your chats"); this.paint(); }
  paint() {
    const c = this.contentEl; c.empty();
    const box = c.createEl("input", { cls: "brain-find", attr: { type: "search", placeholder: "Search your chats…" } });
    box.value = this.find || "";
    box.oninput = () => {
      this.find = box.value; clearTimeout(this.timer);
      this.timer = setTimeout(async () => {
        const f = this.find;
        try { const r = await this.plugin.api("GET", "chats?find=" + encodeURIComponent(f)); if (f === this.find) { this.chats = r.chats; this.paint(); this.contentEl.querySelector(".brain-find").focus(); } }
        catch (e) { new Notice("🧠 " + e.message); }
      }, 300);
    };
    if (!this.chats.length) { c.createEl("p", { text: this.find ? "No chat has all of those words." : "No saved chats yet. Chats are kept automatically after each answer." }); return; }
    const list = c.createDiv("brain-chats");
    for (const ch of this.chats) {
      const row = list.createDiv("brain-chat-row" + (ch.id === this.plugin.chatId ? " is-current" : ""));
      const open = row.createEl("button", { cls: "brain-chat-open" });
      open.createDiv({ text: ch.title, cls: "brain-result-title" });
      open.createDiv({ text: `${new Date(ch.updated * 1000).toLocaleString()} · ${ch.preview}`, cls: "brain-result-snip" });
      open.onclick = async () => { try { await this.plugin.openChat_(ch.id); this.close(); } catch (e) { new Notice("🧠 " + e.message); } };
      const del = row.createEl("button", { text: "🗑", attr: { title: "Delete for good", "aria-label": "Delete" } });
      del.onclick = async () => {
        if (!confirm(`Delete “${ch.title}” for good? It can't be undone.`)) return;
        try {
          await this.plugin.api("DELETE", "chats?id=" + encodeURIComponent(ch.id));
          this.chats = this.chats.filter(x => x.id !== ch.id);
          if (ch.id === this.plugin.chatId) {
            this.plugin.chat = []; this.plugin.chatId = null; this.plugin.chatVer = 0; this.plugin.pins = [];
            this.plugin.app.workspace.getLeavesOfType(VIEW).forEach(l => l.view.render && l.view.render());
          }
          new Notice("🧠 Chat deleted"); this.paint();
        } catch (e) { new Notice("🧠 " + e.message); }
      };
    }
    c.createEl("p", { cls: "brain-fix", text: "Chats are kept on your NAS. 🗑 deletes one for good; older backups on your NAS can still hold it for about 10 weeks." });
  }
  onClose() { this.contentEl.empty(); }
}

/* ------------------------------------------------------------------ search by meaning */
class SearchModal extends SuggestModal {
  constructor(plugin) {
    super(plugin.app); this.plugin = plugin;
    this.setPlaceholder("Search your brain by meaning… (e.g. “money stuff”)");
    this.emptyStateText = "Type to search";
    this.lookup = debounce(async q => {
      try { return (await plugin.api("GET", "search?q=" + encodeURIComponent(q) + "&n=20")).results; }
      catch (e) { new Notice("🧠 " + e.message); return []; }
    }, 250);
  }
  async getSuggestions(q) { return q.trim().length < 2 ? [] : await this.lookup(q); }
  renderSuggestion(r, el) {
    el.addClass("brain-result");
    el.createDiv({ text: r.title, cls: "brain-result-title" });
    el.createDiv({ text: (r.snippet || "").replace(/\*\*/g, ""), cls: "brain-result-snip" });
    el.createDiv({ text: r.path + (r.score != null ? ` · ${Math.round(r.score * 100)}% match` : ""), cls: "brain-result-path" });
  }
  onChooseSuggestion(r) { this.plugin.openNote(r.path); }
}

class ListModal extends SuggestModal {
  constructor(plugin, title, items) { super(plugin.app); this.plugin = plugin; this.items = items; this.setPlaceholder(title); this.emptyStateText = "Nothing connected yet"; }
  getSuggestions(q) { q = q.toLowerCase(); return this.items.filter(i => i.title.toLowerCase().includes(q)); }
  renderSuggestion(i, el) { el.createDiv({ text: i.title }); el.createDiv({ text: i.note, cls: "brain-result-path" }); }
  onChooseSuggestion(i) { this.plugin.openNote(i.path); }
}

class PinModal extends SuggestModal {
  constructor(plugin, onPick) { super(plugin.app); this.onPick = onPick; this.setPlaceholder("Pin which note?"); }
  getSuggestions(q) {
    q = q.toLowerCase();
    return this.app.vault.getMarkdownFiles().filter(f => f.path.toLowerCase().includes(q)).sort((a, b) => b.stat.mtime - a.stat.mtime).slice(0, 50);
  }
  renderSuggestion(f, el) { el.createDiv({ text: f.basename }); el.createDiv({ text: f.path, cls: "brain-result-path" }); }
  onChooseSuggestion(f) { this.onPick(f.path); }
}

class TextModal extends Modal {
  constructor(app, title, placeholder, onSubmit) { super(app); this.title = title; this.placeholder = placeholder; this.onSubmit = onSubmit; }
  onOpen() {
    this.titleEl.setText(this.title);
    const ta = this.contentEl.createEl("textarea", { cls: "brain-textarea", attr: { placeholder: this.placeholder, rows: "4" } });
    new Setting(this.contentEl).addButton(b => b.setButtonText("Save").setCta().onClick(async () => {
      const v = ta.value.trim(); if (!v) return;
      try { await this.onSubmit(v); this.close(); } catch (e) { new Notice("🧠 " + e.message); }
    }));
    ta.focus();
  }
  onClose() { this.contentEl.empty(); }
}

class HistoryModal extends Modal {
  constructor(plugin, path, versions) { super(plugin.app); this.plugin = plugin; this.path = path; this.versions = versions; }
  onOpen() {
    this.titleEl.setText("History: " + this.path.split("/").pop().replace(/\.md$/, ""));
    this.modalEl.addClass("brain-wide");
    const list = this.contentEl.createDiv("brain-vers");
    const view = this.contentEl.createDiv();
    view.createEl("p", { text: "Pick a version to see how it differs from the note now.", cls: "brain-fix" });
    this.versions.forEach((v, i) => {
      const b = list.createEl("button", { cls: "brain-ver" });
      b.createSpan({ text: new Date(v.ts * 1000).toLocaleString() + (i === 0 ? " · latest" : ""), cls: "brain-when" });
      b.createSpan({ text: v.event, cls: "brain-ev" });
      b.createSpan({ text: "+" + v.added, cls: "brain-plus" });
      b.createSpan({ text: "−" + v.removed, cls: "brain-minus" });
      b.onclick = async () => {
        list.querySelectorAll(".brain-ver").forEach(x => x.removeClass("is-on")); b.addClass("is-on");
        view.empty();
        try {
          const d = await this.plugin.api("GET", "history/version?id=" + v.id);
          if (d.same) { view.createEl("p", { text: "This version is the same as the note now.", cls: "brain-fix" }); return; }
          const pre = view.createDiv("brain-diff");
          for (const l of d.diff) pre.createDiv({ text: l || " ", cls: l.startsWith("+") ? "is-add" : l.startsWith("-") ? "is-rem" : l.startsWith("@@") ? "is-hunk" : "" });
          view.createEl("p", { text: "Green = only in this version · red = only in the note now.", cls: "brain-fix" });
          new Setting(view).addButton(x => x.setButtonText("Restore this version").setCta().onClick(async () => {
            try { await this.plugin.api("POST", "history/restore", { id: v.id }); new Notice("🧠 Restored. The text before is kept in history too."); this.close(); }
            catch (e) { new Notice("🧠 " + e.message); }
          }));
        } catch (e) { new Notice("🧠 " + e.message); }
      };
    });
  }
  onClose() { this.contentEl.empty(); }
}

class DeletedModal extends SuggestModal {
  constructor(plugin, notes) { super(plugin.app); this.plugin = plugin; this.notes = notes; this.setPlaceholder("Pick a deleted note to bring back"); }
  getSuggestions(q) { q = q.toLowerCase(); return this.notes.filter(n => (n.title + n.path).toLowerCase().includes(q)); }
  renderSuggestion(n, el) {
    el.createDiv({ text: (n.level === 2 ? "🔒 " : n.level === 1 ? "🏠 " : "") + n.title });
    el.createDiv({ text: `${n.path} · deleted ${new Date(n.deleted * 1000).toLocaleString()}`, cls: "brain-result-path" });
  }
  async onChooseSuggestion(n) {
    try { await this.plugin.api("POST", "history/restore", { id: n.version }); new Notice("🧠 Restored " + n.title); setTimeout(() => this.plugin.openNote(n.path), 1500); }
    catch (e) { new Notice("🧠 " + e.message); }
  }
}

class MemoryModal extends Modal {
  constructor(plugin, items) { super(plugin.app); this.plugin = plugin; this.items = items; }
  onOpen() {
    this.titleEl.setText("💡 Remember these?");
    this.contentEl.createEl("p", { text: "Facts your AI noticed about you. Tick the ones to keep.", cls: "brain-fix" });
    const boxes = this.items.map(it => {
      const row = this.contentEl.createEl("label", { cls: "brain-mem" });
      const cb = row.createEl("input", { attr: { type: "checkbox" } }); cb.checked = true;
      row.createSpan({ text: " " + it.text + (it.privacy === "local" ? "  🏠" : "") });
      return [cb, it];
    });
    new Setting(this.contentEl).addButton(b => b.setButtonText("Remember").setCta().onClick(async () => {
      const picked = boxes.filter(([cb]) => cb.checked).map(([, it]) => it);
      try {
        for (const it of picked) await this.plugin.api("POST", "remember", { text: it.text, privacy: it.privacy === "local" ? "local" : null });
        new Notice(`🧠 Remembered ${picked.length}`); this.close();
      } catch (e) { new Notice("🧠 " + e.message); }
    }));
  }
  onClose() { this.contentEl.empty(); }
}

class StatusModal extends Modal {
  constructor(app, checks) { super(app); this.checks = checks; }
  onOpen() {
    this.titleEl.setText("Brain status");
    const icon = { ok: "✅", warn: "⚠️", fail: "❌" };
    for (const c of this.checks) {
      const row = this.contentEl.createDiv("brain-check");
      row.createSpan({ text: icon[c.status] + " " });
      row.createEl("b", { text: c.name + ": " });
      row.createSpan({ text: c.detail });
      if (c.fix) row.createDiv({ cls: "brain-fix", text: "💡 " + c.fix });
    }
  }
  onClose() { this.contentEl.empty(); }
}

/* ------------------------------------------------------------------ settings */
class BrainSettings extends PluginSettingTab {
  constructor(app, plugin) { super(app, plugin); this.plugin = plugin; }
  display() {
    const el = this.containerEl; el.empty();
    el.createEl("p", { text: "Connect to your brain server (on your NAS). The installer printed the address and token when you set it up." });
    new Setting(el).setName("Brain address").setDesc("For example http://192.168.1.20:8765. Away from home, use the NAS's Tailscale address.")
      .addText(t => t.setPlaceholder("http://<nas-ip>:8765").setValue(this.plugin.settings.url)
        .onChange(async v => { this.plugin.settings.url = v.trim(); await this.plugin.saveSettings(); }));
    new Setting(el).setName("Token").setDesc("Your BRAIN_TOKEN. Stored in this vault's plugin settings.")
      .addText(t => { t.inputEl.type = "password"; t.setValue(this.plugin.settings.token)
        .onChange(async v => { this.plugin.settings.token = v.trim(); await this.plugin.saveSettings(); }); });
    new Setting(el).setName("Which AI answers in Brain Chat").setDesc("Pick it at the top of the Brain Chat panel: Auto, any model on your PC, the NAS, or Claude (cloud, if set up).");
    new Setting(el).setName("Test the connection").addButton(b => b.setButtonText("Test").onClick(async () => {
      try { const i = await this.plugin.api("GET", "info"); new Notice(`🧠 Connected to brain ${i.version}` + (i.chat ? " · Brain Chat ready" : "")); }
      catch (e) { new Notice("🧠 " + e.message, 8000); }
    }));
  }
}

module.exports = BrainPlugin;
