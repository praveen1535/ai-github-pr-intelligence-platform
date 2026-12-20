'use client';
import {useEffect,useState} from 'react';
type Row=Record<string,any>;
const api=async(path:string,opts?:RequestInit)=>{
  const r=await fetch(path,{headers:{'Content-Type':'application/json'},...opts});
  const data=await r.json().catch(()=>({}));
  if(!r.ok) throw new Error(data.error||('Request failed '+r.status));
  return data;
};
const sevClass=(s:string)=>'badge sev-'+String(s||'').toLowerCase();
const riskColor=(n:number)=>n>=60?'#f87171':n>=35?'#fb923c':n>=15?'#facc15':'#4ade80';
function RiskRing({score,size=92}:{score:number,size?:number}){
  const r=(size-12)/2,c=2*Math.PI*r;
  return <div className="ring" style={{width:size,height:size}}>
    <svg width={size} height={size}><circle cx={size/2} cy={size/2} r={r} className="ring-bg"/>
    <circle cx={size/2} cy={size/2} r={r} className="ring-fg" stroke={riskColor(score)}
      strokeDasharray={c} strokeDashoffset={c*(1-score/100)}/></svg>
    <div className="ring-num"><b>{score}</b><span>/100 risk</span></div></div>;
}
function Bar({label,value}:{label:string,value:number}){
  return <div className="bar-row"><span>{label}</span><div className="bar"><i style={{width:value+'%',background:value>=80?'#4ade80':value>=55?'#facc15':'#f87171'}}/></div><b>{value}</b></div>;
}
const NAV=[
 ['dashboard','Dashboard','M3 12l9-9 9 9M5 10v10h5v-6h4v6h5V10'],
 ['repos','Repositories','M4 4h16v16H4zM4 9h16M9 9v11'],
 ['prs','Pull Requests','M6 3v12M6 15a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM18 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 9c0 6-6 3-9 6'],
 ['analyze','Analyze PR','M12 3l1.8 4.6L18 9l-4.2 1.4L12 15l-1.8-4.6L6 9l4.2-1.4zM19 15l.9 2.1L22 18l-2.1.9L19 21l-.9-2.1L16 18l2.1-.9z'],
 ['findings','Approval Queue','M5 12l4 4L19 6'],
 ['analytics','Analytics','M4 20V10M10 20V4M16 20v-8M22 20H2'],
 ['notifications','Notifications','M18 8a6 6 0 1 0-12 0c0 7-3 8-3 8h18s-3-1-3-8M10 21a2 2 0 0 0 4 0'],
 ['settings','Settings','M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19 12a7 7 0 0 0-.1-1.2l2-1.6-2-3.4-2.4 1a7 7 0 0 0-2-1.2L14 3h-4l-.5 2.6a7 7 0 0 0-2 1.2l-2.4-1-2 3.4 2 1.6A7 7 0 0 0 5 12c0 .4 0 .8.1 1.2l-2 1.6 2 3.4 2.4-1a7 7 0 0 0 2 1.2L10 21h4l.5-2.6a7 7 0 0 0 2-1.2l2.4 1 2-3.4-2-1.6c.1-.4.1-.8.1-1.2z'],
] as const;

export default function App(){
  const [page,setPage]=useState<string>('dashboard');
  const [user,setUser]=useState<Row|null>(null);
  const [dash,setDash]=useState<Row|null>(null);
  const [repos,setRepos]=useState<Row[]>([]);
  const [prs,setPrs]=useState<Row[]>([]);
  const [pr,setPr]=useState<Row|null>(null);
  const [findings,setFindings]=useState<Row[]>([]);
  const [analytics,setAnalytics]=useState<Row|null>(null);
  const [notifs,setNotifs]=useState<Row[]>([]);
  const [settings,setSettings]=useState<Row|null>(null);
  const [err,setErr]=useState('');const [msg,setMsg]=useState('');const [busy,setBusy]=useState(false);
  const [search,setSearch]=useState('');const [repoSearch,setRepoSearch]=useState('');
  const [newRepo,setNewRepo]=useState('');
  const [diffTitle,setDiffTitle]=useState('Manual diff analysis');const [diff,setDiff]=useState('');
  const [prUrl,setPrUrl]=useState('');
  const [sevFilter,setSevFilter]=useState('');const [selected,setSelected]=useState<number[]>([]);
  const [edits,setEdits]=useState<Record<number,string>>({});

  const loadAll=async()=>{
    try{
      const [d,r,p,f,n,s]=await Promise.all([
        api('/api/dashboard'),api('/api/repositories'),api('/api/pull-requests'),
        api('/api/findings?status=PENDING'),api('/api/notifications'),api('/api/settings')]);
      setDash(d);setRepos(r);setPrs(p);setFindings(f);setNotifs(n);setSettings(s);
    }catch(e:any){setErr(e.message)}
  };
  useEffect(()=>{api('/api/auth/demo-login',{method:'POST'}).then(d=>setUser(d.user)).catch(()=>{});loadAll();},[]);
  useEffect(()=>{if(page==='analytics')api('/api/analytics').then(setAnalytics).catch(e=>setErr(e.message));},[page]);
  const act=async(fn:()=>Promise<any>,ok?:string)=>{
    setBusy(true);setErr('');setMsg('');
    try{const r=await fn();if(ok)setMsg(ok);await loadAll();return r;}
    catch(e:any){setErr(e.message)}finally{setBusy(false)}
  };
  const openPr=async(id:number)=>{await act(async()=>{setPr(await api('/api/pull-requests/'+id));setPage('review');});};
  const analyzePr=async(id:number)=>{await act(async()=>{
    await api('/api/pull-requests/'+id+'/analyze',{method:'POST'});
    setPr(await api('/api/pull-requests/'+id));setPage('review');
  },'Analysis complete — five agents finished.');};
  const findingAction=async(id:number,status:string)=>{
    await act(()=>api('/api/findings/'+id,{method:'PATCH',body:JSON.stringify({status})}),'Finding '+status.toLowerCase()+'.');
    if(pr) setPr(await api('/api/pull-requests/'+pr.ID));
  };
  const publish=async(id:number)=>{
    const r=await act(()=>api('/api/findings/'+id+'/publish',{method:'POST'}));
    if(r) setMsg(r.message||('Publish status: '+r.status));
    if(pr) setPr(await api('/api/pull-requests/'+pr.ID));
  };
  const unread=notifs.filter(n=>!n.IS_READ).length;

  const FindingCard=({f,showPr}:{f:Row,showPr?:boolean})=>(
    <div className="finding">
      <div className="finding-head">
        <span className={sevClass(f.SEVERITY)}>{f.SEVERITY}</span>
        <span className="badge agent">{f.AGENT} Agent</span>
        <span className="badge ghost">{f.STATUS}</span>
        {f.PUBLISH_STATUS&&f.PUBLISH_STATUS!=='NOT_PUBLISHED'&&<span className="badge ghost">{f.PUBLISH_STATUS}</span>}
        <span className="conf">{Math.round((f.CONFIDENCE||0)*100)}% confidence</span>
      </div>
      <h4>{f.TITLE}</h4>
      <div className="file-line">{showPr&&f.FULL_NAME?f.FULL_NAME+' · PR #'+f.PR_NUMBER+' · ':''}{f.FILE_PATH}:{f.LINE_NUMBER}</div>
      <p>{f.DESCRIPTION}</p>
      <p><b>Impact:</b> {f.IMPACT}</p>
      <p><b>Recommendation:</b> {f.RECOMMENDATION}</p>
      {f.EVIDENCE&&<pre className="code evidence">{f.EVIDENCE}</pre>}
      <label className="lbl">GitHub comment preview (editable before publish)</label>
      <textarea className="comment" value={edits[f.ID]??f.COMMENT_TEXT??''}
        onChange={e=>setEdits({...edits,[f.ID]:e.target.value})} rows={4}/>
      <div className="row-actions">
        <button className="btn ok" disabled={busy} onClick={()=>findingAction(f.ID,'APPROVED')}>Approve</button>
        <button className="btn danger" disabled={busy} onClick={()=>findingAction(f.ID,'REJECTED')}>Reject</button>
        <button className="btn ghost-btn" disabled={busy} onClick={()=>act(()=>api('/api/findings/'+f.ID,{method:'PATCH',body:JSON.stringify({commentText:edits[f.ID]??f.COMMENT_TEXT})}),'Comment saved.')}>Save edit</button>
        <button className="btn primary" disabled={busy||f.STATUS!=='APPROVED'} title={f.STATUS!=='APPROVED'?'Approve first — AI never publishes without human approval':''}
          onClick={()=>publish(f.ID)}>Publish to GitHub</button>
      </div>
    </div>);

  return <div className="layout">
    <aside className="sidebar">
      <div className="brand"><div className="logo">PR</div>
        <div><b>PR Intelligence</b><span>AI Code Review Platform</span></div></div>
      <nav>{NAV.map(([id,label,path])=>(
        <button key={id} className={page===id||(id==='prs'&&page==='review')?'nav active':'nav'} onClick={()=>setPage(id)}>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d={path}/></svg>
          <span>{label}</span>
          {id==='findings'&&findings.length>0&&<em>{findings.length}</em>}
          {id==='notifications'&&unread>0&&<em>{unread}</em>}
        </button>))}</nav>
      <div className="side-foot">
        <div className="status-dot"><i/> {settings?.mode==='LLM_ENHANCED'?'LLM enhanced':'Local agents · demo mode'}</div>
        {user&&<div className="user-chip"><div className="avatar">{String(user.NAME||'P')[0]}</div>
          <div><b>{user.NAME}</b><span>{user.ROLE} · GitHub: praveen1535</span></div></div>}
      </div>
    </aside>
    <main className="main">
      <header className="topbar">
        <div><h1>{page==='review'?'Review Details':NAV.find(n=>n[0]===page)?.[1]||'Dashboard'}</h1>
        <p>Five AI agents review every pull request — bugs, security, performance, quality, tests. Humans approve before anything is published.</p></div>
        <button className="btn primary" onClick={()=>setPage('analyze')}>Analyze a PR</button>
      </header>
      {err&&<div className="alert error">{err}</div>}
      {msg&&<div className="alert ok">{msg}</div>}
      {busy&&<div className="alert info">Agents working…</div>}

      {page==='dashboard'&&dash&&<>
        <section className="stats">
          {[['Connected repositories',dash.repositories],['Pull requests',dash.pullRequests],['Reviews completed',dash.reviews],
            ['Pending findings',dash.pendingFindings],['Critical pending',dash.criticalFindings],['High-risk PRs',dash.highRiskPrs],
            ['Resolved findings',dash.resolvedFindings],['Avg review time',dash.avgReviewMs+' ms']].map(([l,v])=>(
            <div className="stat" key={String(l)}><span>{l}</span><b>{v}</b></div>))}
        </section>
        <section className="grid2">
          <div className="card"><h3>Recent reviews</h3>
            {dash.recentReviews?.length?dash.recentReviews.map((r:Row)=>(
              <button className="list-row" key={r.ID} onClick={()=>openPr(r.PULL_REQUEST_ID)}>
                <div><b>#{r.NUMBER} {r.TITLE}</b><span>{r.FULL_NAME}</span></div>
                <span className="risk-pill" style={{color:riskColor(r.RISK_SCORE),borderColor:riskColor(r.RISK_SCORE)}}>{r.RISK_SCORE} · {r.RISK_CLASS}</span>
              </button>)):<p className="muted">No reviews yet. Open a pull request and run analysis.</p>}
          </div>
          <div className="card"><h3>Findings by agent</h3>
            {(dash.agents||[]).map((a:Row)=><Bar key={a.AGENT} label={a.AGENT} value={Math.min(100,a.C*10)}/>)}
            <h3 style={{marginTop:18}}>Severity distribution</h3>
            {(dash.severity||[]).map((s:Row)=><div className="sev-row" key={s.SEVERITY}><span className={sevClass(s.SEVERITY)}>{s.SEVERITY}</span><b>{s.C}</b></div>)}
            {!dash.agents?.length&&<p className="muted">Run your first analysis to populate agent stats.</p>}
          </div>
        </section>
      </>}

      {page==='repos'&&<>
        <div className="toolbar">
          <input placeholder="Search repositories…" value={repoSearch} onChange={e=>setRepoSearch(e.target.value)}/>
          <input placeholder="Connect owner/repository" value={newRepo} onChange={e=>setNewRepo(e.target.value)}/>
          <button className="btn primary" disabled={busy||!newRepo} onClick={()=>act(async()=>{
            await api('/api/repositories',{method:'POST',body:JSON.stringify({fullName:newRepo})});setNewRepo('');},'Repository connected.')}>Connect</button>
        </div>
        <section className="cards">
          {repos.filter(r=>!repoSearch||String(r.FULL_NAME+r.DESCRIPTION).toLowerCase().includes(repoSearch.toLowerCase())).map(r=>(
            <div className="card repo" key={r.ID}>
              <div className="repo-head"><b>{r.FULL_NAME}</b><span className="badge ghost">{r.INTEGRATION_STATUS}</span></div>
              <p className="muted">{r.DESCRIPTION||'No description'}</p>
              <div className="meta"><span>{r.LANGUAGE||'Java'}</span><span>★ {r.STARS}</span>
                {r.HTML_URL&&<a href={r.HTML_URL} target="_blank" rel="noreferrer">GitHub ↗</a>}</div>
              <label className="toggle"><input type="checkbox" checked={!!r.CONNECTED}
                onChange={e=>act(()=>api('/api/repositories/'+r.ID,{method:'PATCH',body:JSON.stringify({connected:e.target.checked})}))}/> Connected</label>
              <label className="toggle"><input type="checkbox" checked={!!r.AUTO_REVIEW}
                onChange={e=>act(()=>api('/api/repositories/'+r.ID,{method:'PATCH',body:JSON.stringify({autoReview:e.target.checked})}))}/> Auto-review on webhook</label>
            </div>))}
        </section>
      </>}

      {page==='prs'&&<>
        <div className="toolbar"><input placeholder="Search title, repository, author…" value={search}
          onChange={async e=>{setSearch(e.target.value);setPrs(await api('/api/pull-requests?q='+encodeURIComponent(e.target.value)));}}/></div>
        <section className="card">
          {prs.map(p=>(
            <div className="pr-row" key={p.ID}>
              <div className="pr-main"><b>#{p.NUMBER} {p.TITLE}</b>
                <span>{p.FULL_NAME} · {p.AUTHOR} · {p.SOURCE_BRANCH} → {p.TARGET_BRANCH} · {p.STATE}</span>
                <span>{p.PENDING_FINDINGS} pending findings</span></div>
              {p.RISK_SCORE!=null&&<span className="risk-pill" style={{color:riskColor(p.RISK_SCORE),borderColor:riskColor(p.RISK_SCORE)}}>{p.RISK_SCORE} · {p.RISK_CLASS}</span>}
              <button className="btn ghost-btn" onClick={()=>openPr(p.ID)}>View</button>
              <button className="btn primary" disabled={busy} onClick={()=>analyzePr(p.ID)}>Run AI review</button>
            </div>))}
          {!prs.length&&<p className="muted">No pull requests found.</p>}
        </section>
      </>}

      {page==='analyze'&&<section className="grid2">
        <div className="card"><h3>Import a public GitHub PR</h3>
          <p className="muted">Fetches PR metadata and file diffs from the GitHub API (unauthenticated for public repos; set GITHUB_TOKEN for private/higher limits), then runs all five agents.</p>
          <input className="full" placeholder="https://github.com/owner/repo/pull/123" value={prUrl} onChange={e=>setPrUrl(e.target.value)}/>
          <button className="btn primary" disabled={busy||!prUrl} onClick={()=>act(async()=>{
            const r=await api('/api/pull-requests/import',{method:'POST',body:JSON.stringify({url:prUrl})});
            setPr(await api('/api/pull-requests/'+r.pullRequestId));setPage('review');},'PR imported and analyzed.')}>Import &amp; analyze</button>
        </div>
        <div className="card"><h3>Paste a unified diff</h3>
          <input className="full" value={diffTitle} onChange={e=>setDiffTitle(e.target.value)} placeholder="PR title"/>
          <textarea className="diff-input" rows={14} value={diff} onChange={e=>setDiff(e.target.value)}
            placeholder={'diff --git a/src/main/java/com/app/UserService.java b/src/main/java/com/app/UserService.java\n--- a/...\n+++ b/...\n@@ -1,3 +1,8 @@\n+    // your added Java code'}/>
          <button className="btn primary" disabled={busy||!diff.trim()} onClick={()=>act(async()=>{
            const r=await api('/api/pull-requests/manual',{method:'POST',body:JSON.stringify({title:diffTitle,diff})});
            setPr(await api('/api/pull-requests/'+r.pullRequestId));setPage('review');},'Diff analyzed.')}>Analyze diff</button>
        </div>
      </section>}

      {page==='review'&&pr&&<>
        <section className="card">
          <div className="review-head">
            <div><h2>#{pr.NUMBER} {pr.TITLE}</h2>
              <p className="muted">{pr.FULL_NAME} · {pr.AUTHOR} · {pr.SOURCE_BRANCH} → {pr.TARGET_BRANCH} · {pr.STATE}
              {pr.HTML_URL&&<> · <a href={pr.HTML_URL} target="_blank" rel="noreferrer">Open on GitHub ↗</a></>}</p>
              {pr.BODY&&<p>{pr.BODY}</p>}</div>
            {pr.latestReview&&<RiskRing score={pr.latestReview.RISK_SCORE}/>}
          </div>
          <button className="btn primary" disabled={busy} onClick={()=>analyzePr(pr.ID)}>Re-run AI review</button>
          {pr.latestReview?<>
            <h3>AI summary</h3><pre className="summary">{pr.latestReview.SUMMARY}</pre>
            <p className="muted">{pr.latestReview.EXPLANATION}</p>
            <div className="grid2">
              <div><h3>Category health scores</h3>
                <Bar label="Security" value={pr.latestReview.SECURITY_SCORE}/>
                <Bar label="Correctness" value={pr.latestReview.BUG_SCORE}/>
                <Bar label="Performance" value={pr.latestReview.PERFORMANCE_SCORE}/>
                <Bar label="Code quality" value={pr.latestReview.QUALITY_SCORE}/>
                <Bar label="Testing" value={pr.latestReview.TESTING_SCORE}/></div>
              <div><h3>Agent execution</h3>
                {(pr.latestReview.metrics||[]).map((m:Row)=>(
                  <div className="sev-row" key={m.ID}><span>{m.AGENT} Agent</span><b>{m.FINDINGS} findings · {m.DURATION_MS} ms</b></div>))}
                <h3 style={{marginTop:14}}>Review history</h3>
                {(pr.reviewHistory||[]).map((h:Row)=>(
                  <div className="sev-row" key={h.ID}><span>Review #{h.ID}</span><b style={{color:riskColor(h.RISK_SCORE)}}>{h.RISK_SCORE} {h.RISK_CLASS}</b></div>))}
              </div>
            </div>
          </>:<p className="muted">Not analyzed yet — run the AI review.</p>}
        </section>
        <section className="card"><h3>Changed files &amp; diff</h3>
          {(pr.files||[]).map((f:Row,i:number)=>(
            <details key={i} open={i===0}><summary>{f.path} <span className="add">+{f.additions}</span> <span className="del">-{f.deletions}</span></summary>
              <pre className="code diff">{String(f.patch).split('\n').map((line:string,j:number)=>(
                <span key={j} className={line.startsWith('+')&&!line.startsWith('+++')?'line-add':line.startsWith('-')&&!line.startsWith('---')?'line-del':line.startsWith('@@')?'line-hunk':''}>{line+'\n'}</span>))}</pre>
            </details>))}
        </section>
        {pr.latestReview&&<section><h3 className="section-title">Findings ({pr.latestReview.findings?.length||0})</h3>
          {(pr.latestReview.findings||[]).map((f:Row)=><FindingCard key={f.ID} f={f}/>)}
          {!pr.latestReview.findings?.length&&<div className="card">No findings — clean PR.</div>}
        </section>}
      </>}

      {page==='findings'&&<>
        <div className="toolbar">
          <select value={sevFilter} onChange={e=>setSevFilter(e.target.value)}>
            <option value="">All severities</option>{['CRITICAL','HIGH','MEDIUM','LOW'].map(s=><option key={s}>{s}</option>)}
          </select>
          <button className="btn ok" disabled={!selected.length||busy} onClick={()=>act(async()=>{
            await api('/api/findings/bulk',{method:'POST',body:JSON.stringify({ids:selected,status:'APPROVED'})});setSelected([]);},'Bulk approved.')}>Approve selected ({selected.length})</button>
          <button className="btn danger" disabled={!selected.length||busy} onClick={()=>act(async()=>{
            await api('/api/findings/bulk',{method:'POST',body:JSON.stringify({ids:selected,status:'REJECTED'})});setSelected([]);},'Bulk rejected.')}>Reject selected</button>
          <span className="muted">AI never publishes without your approval.</span>
        </div>
        {findings.filter(f=>!sevFilter||f.SEVERITY===sevFilter).map(f=>(
          <div key={f.ID} className="selectable">
            <label className="check"><input type="checkbox" checked={selected.includes(f.ID)}
              onChange={e=>setSelected(e.target.checked?[...selected,f.ID]:selected.filter(x=>x!==f.ID))}/> select</label>
            <FindingCard f={f} showPr/>
          </div>))}
        {!findings.length&&<div className="card">Approval queue is empty. Run an analysis from Pull Requests.</div>}
      </>}

      {page==='analytics'&&analytics&&<section className="grid2">
        <div className="card"><h3>Severity distribution</h3>
          {(analytics.severity||[]).map((s:Row)=><div className="sev-row" key={s.SEVERITY}><span className={sevClass(s.SEVERITY)}>{s.SEVERITY}</span><b>{s.C}</b></div>)}
          <h3 style={{marginTop:16}}>Category distribution</h3>
          {(analytics.category||[]).map((s:Row)=><div className="sev-row" key={s.CATEGORY}><span>{s.CATEGORY}</span><b>{s.C}</b></div>)}
          <h3 style={{marginTop:16}}>Agent acceptance (false-positive signal)</h3>
          {(analytics.agentAcceptance||[]).map((s:Row,i:number)=><div className="sev-row" key={i}><span>{s.AGENT} · {s.STATUS}</span><b>{s.C}</b></div>)}
        </div>
        <div className="card"><h3>Review history</h3>
          {(analytics.reviews||[]).map((r:Row)=><div className="sev-row" key={r.ID}><span>{r.FULL_NAME} — {r.TITLE}</span>
            <b style={{color:riskColor(r.RISK_SCORE)}}>{r.RISK_SCORE} {r.RISK_CLASS} · {r.DURATION_MS}ms</b></div>)}
          <h3 style={{marginTop:16}}>Webhook events</h3>
          {(analytics.webhooks||[]).map((w:Row)=><div className="sev-row" key={w.ID}><span>{w.EVENT_TYPE} {w.ACTION}</span><b>{w.STATUS}</b></div>)}
          {!analytics.webhooks?.length&&<p className="muted">No webhooks received yet. POST to /api/webhooks/github (see README).</p>}
          <h3 style={{marginTop:16}}>Audit log</h3>
          {(analytics.audit||[]).slice(0,12).map((a:Row)=><div className="sev-row" key={a.ID}><span>{a.ACTOR} · {a.ACTION}</span><b className="audit-detail">{a.DETAIL}</b></div>)}
        </div>
      </section>}

      {page==='notifications'&&<section className="card">
        {notifs.map(n=>(
          <div className={'notif '+(n.IS_READ?'read':'')} key={n.ID}>
            <div><b>{n.TITLE}</b><p className="muted">{n.BODY}</p></div>
            <span className="badge ghost">{n.KIND}</span>
            {!n.IS_READ&&<button className="btn ghost-btn" onClick={()=>act(()=>api('/api/notifications/'+n.ID+'/read',{method:'PATCH'}))}>Mark read</button>}
          </div>))}
        {!notifs.length&&<p className="muted">No notifications.</p>}
      </section>}

      {page==='settings'&&settings&&<section className="grid2">
        <div className="card"><h3>Integration status</h3>
          {[['GitHub token (publish/import private)',settings.githubTokenConfigured],
            ['GitHub OAuth app',settings.githubOAuthConfigured],
            ['Webhook secret (HMAC verification)',settings.webhookSecretConfigured],
            ['LLM provider ('+(settings.llmModel||'model')+')',settings.llmConfigured]].map(([l,v])=>(
            <div className="sev-row" key={String(l)}><span>{l}</span>
              <span className={'badge '+(v?'ok-badge':'warn-badge')}>{v?'Configured':'Not configured — demo mode'}</span></div>))}
          <p className="muted">{settings.note}</p>
          <p className="muted">Mode: <b>{settings.mode}</b>. Agents: {(settings.agents||[]).join(', ')}.</p>
        </div>
        <div className="card"><h3>How to enable real integrations</h3>
          <pre className="code">{`GITHUB_TOKEN=ghp_...            # publish comments, private repos
GITHUB_WEBHOOK_SECRET=...       # verify webhook signatures
GITHUB_OAUTH_CLIENT_ID=...      # real GitHub sign-in
GITHUB_OAUTH_CLIENT_SECRET=...
LLM_API_KEY=sk-...              # LLM-enhanced summaries
LLM_BASE_URL=https://api.openai.com/v1
LLM_MODEL=gpt-4o-mini
SPRING_DATASOURCE_URL=jdbc:postgresql://...`}</pre>
          <p className="muted">Webhook URL: <code>POST /api/webhooks/github</code> — subscribe to Pull request events. Roles: Developer, Team Lead, Administrator (demo user is Team Lead).</p>
        </div>
      </section>}
      <footer className="foot">AI GitHub PR Intelligence Platform · Spring Boot + React · Human approval required before publishing · Demo data resets on free-tier restart</footer>
    </main>
  </div>;
}
