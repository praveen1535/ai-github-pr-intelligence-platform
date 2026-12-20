package com.praveen.printel;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import com.praveen.printel.DiffParser.*;
@Service
public class AnalysisService {
  final Store store; final ObjectMapper json=new ObjectMapper();
  @Value("${app.github.token:}") String githubToken;
  @Value("${app.llm.api-key:}") String llmKey;
  @Value("${app.llm.base-url:}") String llmBase;
  @Value("${app.llm.model:}") String llmModel;
  public AnalysisService(Store store){this.store=store;}

  public Map<String,Object> analyze(long prId){
    var pr=store.one("SELECT * FROM pull_requests WHERE id=?",prId);
    if(pr==null) throw new IllegalArgumentException("Pull request not found");
    long t0=System.currentTimeMillis();
    String diff=String.valueOf(pr.getOrDefault("DIFF_TEXT",""));
    List<ChangedFile> files=DiffParser.parse(diff);
    store.u("DELETE FROM changed_files WHERE pull_request_id=?",prId);
    for(ChangedFile f:files) store.insert("INSERT INTO changed_files(pull_request_id,path,additions,deletions,patch) VALUES(?,?,?,?,?)",
      prId,f.path,f.additions,f.deletions,f.patch);
    Map<String,List<Agents.Finding>> byAgent=new LinkedHashMap<>();
    Map<String,Long> timings=new LinkedHashMap<>();
    record AgentRun(String name,java.util.function.Supplier<List<Agents.Finding>> fn){}
    for(AgentRun a:List.of(
        new AgentRun("Bug Detection",()->Agents.bug(files)),
        new AgentRun("Security",()->Agents.security(files)),
        new AgentRun("Performance",()->Agents.performance(files)),
        new AgentRun("Code Quality",()->Agents.quality(files)),
        new AgentRun("Test Coverage",()->Agents.tests(files)))){
      long s=System.currentTimeMillis();
      try{ byAgent.put(a.name(),a.fn().get()); }
      catch(Exception e){ byAgent.put(a.name(),List.of()); }
      timings.put(a.name(),System.currentTimeMillis()-s);
    }
    List<Agents.Finding> all=new ArrayList<>();
    byAgent.values().forEach(all::addAll);
    Map<String,Agents.Finding> seen=new LinkedHashMap<>();
    for(var x:all) seen.putIfAbsent(x.agent()+"|"+x.file()+"|"+x.line()+"|"+x.title(),x);
    List<Agents.Finding> findings=new ArrayList<>(seen.values());
    Map<String,Integer> sev=Map.of("CRITICAL",0,"HIGH",1,"MEDIUM",2,"LOW",3);
    findings.sort(Comparator.comparingInt(x->sev.getOrDefault(x.severity(),4)));
    Agents.Risk risk=Agents.risk(findings);
    String summary=Agents.summary(String.valueOf(pr.get("TITLE")),files,findings,risk);
    summary=enhanceWithLlm(summary,findings);
    long dur=System.currentTimeMillis()-t0;
    long reviewId=store.insert("INSERT INTO code_reviews(pull_request_id,status,summary,risk_score,risk_class,security_score,bug_score,performance_score,quality_score,testing_score,explanation,duration_ms) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
      prId,"COMPLETED",summary,risk.overall(),risk.classification(),
      risk.categoryScores().get("SECURITY"),risk.categoryScores().get("BUG"),risk.categoryScores().get("PERFORMANCE"),
      risk.categoryScores().get("QUALITY"),risk.categoryScores().get("TESTING"),risk.explanation(),dur);
    for(var x:findings){
      String comment="**["+x.severity()+"] "+x.title()+"**\n\n"+x.description()+"\n\nImpact: "+x.impact()+"\n\nRecommendation: "+x.recommendation();
      store.insert("INSERT INTO review_findings(review_id,agent,category,title,severity,file_path,line_number,description,impact,recommendation,confidence,evidence,comment_text) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
        reviewId,x.agent(),x.category(),x.title(),x.severity(),x.file(),x.line(),x.description(),x.impact(),x.recommendation(),x.confidence(),x.evidence(),comment);
    }
    timings.forEach((agent,ms)->store.insert("INSERT INTO analysis_metrics(review_id,agent,duration_ms,findings) VALUES(?,?,?,?)",
      reviewId,agent,ms,byAgent.get(agent).size()));
    store.notify("Review completed: PR #"+pr.get("NUMBER"),
      findings.size()+" findings, risk "+risk.overall()+"/100 ("+risk.classification()+")",
      risk.overall()>=35?"CRITICAL":"INFO");
    store.audit("system","ANALYZE","PR "+prId+" review "+reviewId+" findings "+findings.size());
    return reviewDetail(reviewId);
  }
  String enhanceWithLlm(String summary,List<Agents.Finding> findings){
    if(llmKey==null||llmKey.isBlank()) return summary+"\n(Generated locally by rule-based agents; configure LLM_API_KEY for LLM-enhanced summaries.)";
    try{
      String body=json.writeValueAsString(Map.of("model",llmModel,"messages",List.of(
        Map.of("role","system","content","Rewrite this PR review summary concisely for a developer. Keep facts."),
        Map.of("role","user","content",summary))));
      var req=HttpRequest.newBuilder(URI.create(llmBase.replaceAll("/$","")+"/chat/completions"))
        .timeout(Duration.ofSeconds(20)).header("Authorization","Bearer "+llmKey)
        .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
      var resp=HttpClient.newHttpClient().send(req,HttpResponse.BodyHandlers.ofString());
      if(resp.statusCode()/100==2){
        String txt=json.readTree(resp.body()).path("choices").path(0).path("message").path("content").asText("");
        if(!txt.isBlank()) return txt+"\n(LLM-enhanced summary; findings from local agents.)";
      }
    }catch(Exception ignored){}
    return summary+"\n(LLM configured but unavailable; local summary shown.)";
  }
  public Map<String,Object> reviewDetail(long reviewId){
    var review=store.one("SELECT * FROM code_reviews WHERE id=?",reviewId);
    if(review==null) return null;
    Map<String,Object> out=new LinkedHashMap<>(review);
    out.put("findings",store.q("SELECT * FROM review_findings WHERE review_id=? ORDER BY CASE severity WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END,id",reviewId));
    out.put("metrics",store.q("SELECT * FROM analysis_metrics WHERE review_id=?",reviewId));
    return out;
  }
  /** Fetch a public PR via GitHub API (unauthenticated, or token if configured). */
  public Map<String,Object> importGithubPr(String url) throws Exception{
    var m=java.util.regex.Pattern.compile("github\\.com/([^/]+)/([^/]+)/pull/(\\d+)").matcher(url==null?"":url);
    if(!m.find()) throw new IllegalArgumentException("Enter a GitHub PR URL like https://github.com/owner/repo/pull/123");
    String owner=m.group(1),repo=m.group(2); int number=Integer.parseInt(m.group(3));
    JsonNode pr=gh("/repos/"+owner+"/"+repo+"/pulls/"+number);
    JsonNode filesNode=gh("/repos/"+owner+"/"+repo+"/pulls/"+number+"/files?per_page=100");
    StringBuilder diff=new StringBuilder();
    for(JsonNode fn:filesNode){
      String path=fn.path("filename").asText();
      diff.append("diff --git a/").append(path).append(" b/").append(path).append("\n");
      diff.append("--- a/").append(path).append("\n+++ b/").append(path).append("\n");
      diff.append(fn.path("patch").asText("")).append("\n");
    }
    long repoId=upsertRepo(owner,repo,pr.path("base").path("repo").path("description").asText(""),
      pr.path("base").path("repo").path("language").asText("Java"),
      pr.path("base").path("repo").path("html_url").asText("https://github.com/"+owner+"/"+repo));
    long prId=store.insert("INSERT INTO pull_requests(repository_id,number,title,body,author,source_branch,target_branch,state,html_url,diff_text) VALUES(?,?,?,?,?,?,?,?,?,?)",
      repoId,number,pr.path("title").asText("Imported PR"),pr.path("body").asText(""),
      pr.path("user").path("login").asText("unknown"),pr.path("head").path("ref").asText(""),
      pr.path("base").path("ref").asText("main"),pr.path("state").asText("OPEN").toUpperCase(),
      pr.path("html_url").asText(url),diff.toString());
    store.audit("user","IMPORT_PR",owner+"/"+repo+"#"+number);
    return Map.of("pullRequestId",prId,"repositoryId",repoId,"files",filesNode.size());
  }
  public long upsertRepo(String owner,String name,String desc,String lang,String html){
    var ex=store.one("SELECT id FROM repositories WHERE full_name=?",owner+"/"+name);
    if(ex!=null) return ((Number)ex.get("ID")).longValue();
    long id=store.insert("INSERT INTO repositories(owner,name,full_name,description,language,integration_status,html_url) VALUES(?,?,?,?,?,?,?)",
      owner,name,owner+"/"+name,desc,lang,"CONNECTED",html);
    store.insert("INSERT INTO repository_settings(repository_id,severity_threshold,excluded_paths) VALUES(?,?,?)",id,"MEDIUM","target/,node_modules/");
    return id;
  }
  JsonNode gh(String path) throws Exception{
    var b=HttpRequest.newBuilder(URI.create("https://api.github.com"+path))
      .timeout(Duration.ofSeconds(20)).header("Accept","application/vnd.github+json")
      .header("User-Agent","ai-github-pr-intelligence-platform");
    if(githubToken!=null&&!githubToken.isBlank()) b.header("Authorization","Bearer "+githubToken);
    var resp=HttpClient.newHttpClient().send(b.GET().build(),HttpResponse.BodyHandlers.ofString());
    if(resp.statusCode()/100!=2) throw new IllegalStateException("GitHub API "+resp.statusCode()+": "+
      (resp.statusCode()==404?"PR not found or private (configure GITHUB_TOKEN)":resp.statusCode()==403?"rate limited (configure GITHUB_TOKEN)":"request failed"));
    return json.readTree(resp.body());
  }
  /** Publish approved finding comments. Simulated-blocked unless GITHUB_TOKEN configured. */
  public Map<String,Object> publish(long findingId){
    var f=store.one("SELECT rf.*,cr.pull_request_id FROM review_findings rf JOIN code_reviews cr ON cr.id=rf.review_id WHERE rf.id=?",findingId);
    if(f==null) throw new IllegalArgumentException("Finding not found");
    if(!"APPROVED".equals(f.get("STATUS"))) throw new IllegalStateException("Only APPROVED findings can be published (human approval required)");
    if(githubToken==null||githubToken.isBlank()){
      store.u("UPDATE review_findings SET publish_status='SIMULATED_BLOCKED_NO_TOKEN' WHERE id=?",findingId);
      store.insert("INSERT INTO review_comments(finding_id,body,publish_status) VALUES(?,?,?)",findingId,
        String.valueOf(f.get("COMMENT_TEXT")),"SIMULATED_BLOCKED_NO_TOKEN");
      store.audit("user","PUBLISH_BLOCKED","Finding "+findingId+" not published: GITHUB_TOKEN not configured");
      return Map.of("status","SIMULATED_BLOCKED_NO_TOKEN","message",
        "Not published: GITHUB_TOKEN is not configured on the server. Comment preview is saved and ready. This is simulated, not posted to GitHub.");
    }
    try{
      var pr=store.one("SELECT pr.*,r.owner,r.name FROM pull_requests pr JOIN repositories r ON r.id=pr.repository_id WHERE pr.id=?",f.get("PULL_REQUEST_ID"));
      String path="/repos/"+pr.get("OWNER")+"/"+pr.get("NAME")+"/pulls/"+pr.get("NUMBER")+"/comments";
      String body=json.writeValueAsString(Map.of("body",String.valueOf(f.get("COMMENT_TEXT")),
        "path",String.valueOf(f.get("FILE_PATH")),"line",((Number)f.get("LINE_NUMBER")).intValue(),"side","RIGHT"));
      var req=HttpRequest.newBuilder(URI.create("https://api.github.com"+path))
        .timeout(Duration.ofSeconds(20)).header("Authorization","Bearer "+githubToken)
        .header("Accept","application/vnd.github+json").header("User-Agent","ai-github-pr-intelligence-platform")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build();
      var resp=HttpClient.newHttpClient().send(req,HttpResponse.BodyHandlers.ofString());
      if(resp.statusCode()/100!=2) throw new IllegalStateException("GitHub publish failed "+resp.statusCode());
      String html=json.readTree(resp.body()).path("html_url").asText("");
      store.u("UPDATE review_findings SET publish_status='PUBLISHED' WHERE id=?",findingId);
      store.insert("INSERT INTO review_comments(finding_id,body,publish_status,github_url) VALUES(?,?,?,?)",
        findingId,String.valueOf(f.get("COMMENT_TEXT")),"PUBLISHED",html);
      store.notify("Comment published to GitHub","Finding #"+findingId+" posted as inline review comment.","INFO");
      return Map.of("status","PUBLISHED","githubUrl",html);
    }catch(IllegalStateException e){ throw e; }
    catch(Exception e){ throw new IllegalStateException("Publish failed: "+e.getMessage()); }
  }
}
