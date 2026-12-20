package com.praveen.printel;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.beans.factory.annotation.Value;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import com.fasterxml.jackson.databind.*;
@RestController @RequestMapping("/api") @CrossOrigin(origins="*")
public class ApiController {
  final Store store; final AnalysisService analysis; final ObjectMapper json=new ObjectMapper();
  @Value("${app.github.token:}") String githubToken;
  @Value("${app.github.webhook-secret:}") String webhookSecret;
  @Value("${app.github.oauth-client-id:}") String oauthId;
  @Value("${app.llm.api-key:}") String llmKey;
  @Value("${app.llm.model:}") String llmModel;
  public ApiController(Store store,AnalysisService analysis){this.store=store;this.analysis=analysis;}

  @GetMapping("/health") public Map<String,Object> health(){return Map.of("status","UP","service","ai-github-pr-intelligence-platform");}
  @PostMapping("/auth/demo-login") public Map<String,Object> demoLogin(){
    var user=store.one("SELECT * FROM users ORDER BY id LIMIT 1");
    store.audit(String.valueOf(user.get("NAME")),"DEMO_LOGIN","Demo session started");
    return Map.of("user",user,"mode","DEMO","note","Demo login. Configure GitHub OAuth (GITHUB_OAUTH_CLIENT_ID/SECRET) for real sign-in.");
  }
  @GetMapping("/auth/github") public ResponseEntity<?> githubOAuth(){
    if(oauthId==null||oauthId.isBlank())
      return ResponseEntity.status(501).body(Map.of("error","GitHub OAuth not configured. Set GITHUB_OAUTH_CLIENT_ID and GITHUB_OAUTH_CLIENT_SECRET (see README). Demo login is available."));
    return ResponseEntity.status(302).header("Location",
      "https://github.com/login/oauth/authorize?client_id="+oauthId+"&scope=repo%20read:user").build();
  }
  @GetMapping("/dashboard") public Map<String,Object> dashboard(){
    Map<String,Object> out=new LinkedHashMap<>();
    out.put("repositories",count("SELECT COUNT(*) FROM repositories WHERE connected=TRUE"));
    out.put("pullRequests",count("SELECT COUNT(*) FROM pull_requests"));
    out.put("reviews",count("SELECT COUNT(*) FROM code_reviews"));
    out.put("openReviews",count("SELECT COUNT(DISTINCT pull_request_id) FROM code_reviews"));
    out.put("criticalFindings",count("SELECT COUNT(*) FROM review_findings WHERE severity='CRITICAL' AND status='PENDING'"));
    out.put("pendingFindings",count("SELECT COUNT(*) FROM review_findings WHERE status='PENDING'"));
    out.put("highRiskPrs",count("SELECT COUNT(*) FROM code_reviews WHERE risk_score>=35"));
    out.put("resolvedFindings",count("SELECT COUNT(*) FROM review_findings WHERE status IN ('APPROVED','REJECTED')"));
    var avg=store.one("SELECT AVG(duration_ms) AS a FROM code_reviews");
    out.put("avgReviewMs",avg==null||avg.get("A")==null?0:((Number)avg.get("A")).longValue());
    out.put("recentReviews",store.q("SELECT cr.*,pr.title,pr.number,r.full_name FROM code_reviews cr JOIN pull_requests pr ON pr.id=cr.pull_request_id JOIN repositories r ON r.id=pr.repository_id ORDER BY cr.id DESC LIMIT 8"));
    out.put("severity",store.q("SELECT severity,COUNT(*) AS c FROM review_findings GROUP BY severity"));
    out.put("agents",store.q("SELECT agent,COUNT(*) AS c FROM review_findings GROUP BY agent"));
    return out;
  }
  long count(String sql){ Integer n=store.jdbc.queryForObject(sql,Integer.class); return n==null?0:n; }

  @GetMapping("/repositories") public List<Map<String,Object>> repos(@RequestParam(required=false) String q){
    if(q==null||q.isBlank()) return store.q("SELECT * FROM repositories ORDER BY id");
    return store.q("SELECT * FROM repositories WHERE LOWER(full_name) LIKE ? OR LOWER(description) LIKE ? ORDER BY id",
      "%"+q.toLowerCase()+"%","%"+q.toLowerCase()+"%");
  }
  @PostMapping("/repositories") public Map<String,Object> connectRepo(@RequestBody Map<String,String> body){
    String full=body.getOrDefault("fullName","").trim();
    String[] parts=full.split("/");
    if(parts.length!=2) throw new IllegalArgumentException("Use owner/repository format");
    long id=analysis.upsertRepo(parts[0],parts[1],body.getOrDefault("description",""),"Java","https://github.com/"+full);
    store.u("UPDATE repositories SET connected=TRUE WHERE id=?",id);
    store.audit("user","CONNECT_REPO",full);
    return store.one("SELECT * FROM repositories WHERE id=?",id);
  }
  @PatchMapping("/repositories/{id}") public Map<String,Object> patchRepo(@PathVariable long id,@RequestBody Map<String,Object> body){
    if(body.containsKey("connected")) store.u("UPDATE repositories SET connected=? WHERE id=?",body.get("connected"),id);
    if(body.containsKey("autoReview")) store.u("UPDATE repositories SET auto_review=? WHERE id=?",body.get("autoReview"),id);
    store.audit("user","UPDATE_REPO","repo "+id+" "+body);
    return store.one("SELECT * FROM repositories WHERE id=?",id);
  }
  @GetMapping("/pull-requests") public List<Map<String,Object>> prs(@RequestParam(required=false) String q){
    String base="SELECT pr.id,pr.repository_id,pr.number,pr.title,pr.author,pr.source_branch,pr.target_branch,pr.state,pr.html_url,pr.created_at,r.full_name,"+
      "(SELECT risk_score FROM code_reviews WHERE pull_request_id=pr.id ORDER BY id DESC LIMIT 1) AS risk_score,"+
      "(SELECT risk_class FROM code_reviews WHERE pull_request_id=pr.id ORDER BY id DESC LIMIT 1) AS risk_class,"+
      "(SELECT COUNT(*) FROM review_findings rf JOIN code_reviews cr ON cr.id=rf.review_id WHERE cr.pull_request_id=pr.id AND rf.status='PENDING') AS pending_findings "+
      "FROM pull_requests pr JOIN repositories r ON r.id=pr.repository_id ";
    if(q==null||q.isBlank()) return store.q(base+"ORDER BY pr.id DESC");
    return store.q(base+"WHERE LOWER(pr.title) LIKE ? OR LOWER(r.full_name) LIKE ? OR LOWER(pr.author) LIKE ? ORDER BY pr.id DESC",
      "%"+q.toLowerCase()+"%","%"+q.toLowerCase()+"%","%"+q.toLowerCase()+"%");
  }
  @GetMapping("/pull-requests/{id}") public Map<String,Object> pr(@PathVariable long id){
    var pr=store.one("SELECT pr.*,r.full_name FROM pull_requests pr JOIN repositories r ON r.id=pr.repository_id WHERE pr.id=?",id);
    if(pr==null) throw new IllegalArgumentException("Pull request not found");
    Map<String,Object> out=new LinkedHashMap<>(pr);
    out.put("files",DiffParser.parse(String.valueOf(pr.getOrDefault("DIFF_TEXT",""))).stream().map(f->Map.of(
      "path",f.path,"additions",f.additions,"deletions",f.deletions,"patch",f.patch)).toList());
    out.put("commits",store.q("SELECT * FROM commits WHERE pull_request_id=?",id));
    var latest=store.one("SELECT id FROM code_reviews WHERE pull_request_id=? ORDER BY id DESC LIMIT 1",id);
    out.put("latestReview",latest==null?null:analysis.reviewDetail(((Number)latest.get("ID")).longValue()));
    out.put("reviewHistory",store.q("SELECT id,risk_score,risk_class,status,duration_ms,created_at FROM code_reviews WHERE pull_request_id=? ORDER BY id DESC",id));
    return out;
  }
  @PostMapping("/pull-requests/manual") public Map<String,Object> manual(@RequestBody Map<String,String> body){
    String diff=body.getOrDefault("diff","");
    if(diff.isBlank()) throw new IllegalArgumentException("Paste a unified diff to analyze");
    long repoId=analysis.upsertRepo("manual","pasted-diff","Manually pasted diffs","Java","");
    long prId=store.insert("INSERT INTO pull_requests(repository_id,number,title,body,author,source_branch,target_branch,state,html_url,diff_text) VALUES(?,?,?,?,?,?,?,?,?,?)",
      repoId,(int)(System.currentTimeMillis()%100000),body.getOrDefault("title","Manual diff analysis"),"","you",
      body.getOrDefault("sourceBranch","feature/manual"),"main","OPEN","",diff);
    return Map.of("pullRequestId",prId,"review",analysis.analyze(prId));
  }
  @PostMapping("/pull-requests/import") public Map<String,Object> importPr(@RequestBody Map<String,String> body) throws Exception{
    var r=analysis.importGithubPr(body.getOrDefault("url",""));
    long prId=((Number)r.get("pullRequestId")).longValue();
    return Map.of("pullRequestId",prId,"review",analysis.analyze(prId));
  }
  @PostMapping("/pull-requests/{id}/analyze") public Map<String,Object> analyze(@PathVariable long id){ return analysis.analyze(id); }

  @GetMapping("/findings") public List<Map<String,Object>> findings(@RequestParam(required=false) String status,
      @RequestParam(required=false) String severity){
    StringBuilder sql=new StringBuilder("SELECT rf.*,pr.title AS pr_title,pr.number AS pr_number,r.full_name FROM review_findings rf "+
      "JOIN code_reviews cr ON cr.id=rf.review_id JOIN pull_requests pr ON pr.id=cr.pull_request_id JOIN repositories r ON r.id=pr.repository_id WHERE 1=1");
    List<Object> args=new ArrayList<>();
    if(status!=null&&!status.isBlank()){sql.append(" AND rf.status=?");args.add(status);}
    if(severity!=null&&!severity.isBlank()){sql.append(" AND rf.severity=?");args.add(severity);}
    sql.append(" ORDER BY rf.id DESC LIMIT 200");
    return store.q(sql.toString(),args.toArray());
  }
  @PatchMapping("/findings/{id}") public Map<String,Object> patchFinding(@PathVariable long id,@RequestBody Map<String,String> body){
    if(body.containsKey("status")){
      String st=body.get("status").toUpperCase();
      if(!List.of("APPROVED","REJECTED","PENDING").contains(st)) throw new IllegalArgumentException("Invalid status");
      store.u("UPDATE review_findings SET status=? WHERE id=?",st,id);
      store.insert("INSERT INTO finding_approvals(finding_id,reviewer,decision) VALUES(?,?,?)",id,
        body.getOrDefault("reviewer","Praveen Bandi (Team Lead)"),st);
      store.audit("user","FINDING_"+st,"finding "+id);
    }
    if(body.containsKey("commentText")) store.u("UPDATE review_findings SET comment_text=? WHERE id=?",body.get("commentText"),id);
    return store.one("SELECT * FROM review_findings WHERE id=?",id);
  }
  @PostMapping("/findings/bulk") public Map<String,Object> bulk(@RequestBody Map<String,Object> body){
    String st=String.valueOf(body.getOrDefault("status","")).toUpperCase();
    List<?> ids=(List<?>)body.getOrDefault("ids",List.of());
    int n=0;
    for(Object o:ids){ long id=((Number)o).longValue();
      store.u("UPDATE review_findings SET status=? WHERE id=?",st,id);
      store.insert("INSERT INTO finding_approvals(finding_id,reviewer,decision) VALUES(?,?,?)",id,"Praveen Bandi (Team Lead)",st);
      n++; }
    store.audit("user","BULK_"+st,n+" findings");
    return Map.of("updated",n,"status",st);
  }
  @PostMapping("/findings/{id}/publish") public Map<String,Object> publish(@PathVariable long id){ return analysis.publish(id); }

  @GetMapping("/analytics") public Map<String,Object> analytics(){
    Map<String,Object> out=new LinkedHashMap<>();
    out.put("severity",store.q("SELECT severity,COUNT(*) AS c FROM review_findings GROUP BY severity"));
    out.put("category",store.q("SELECT category,COUNT(*) AS c FROM review_findings GROUP BY category"));
    out.put("agentAcceptance",store.q("SELECT agent,status,COUNT(*) AS c FROM review_findings GROUP BY agent,status"));
    out.put("reviews",store.q("SELECT cr.id,cr.risk_score,cr.risk_class,cr.duration_ms,cr.created_at,pr.title,r.full_name FROM code_reviews cr JOIN pull_requests pr ON pr.id=cr.pull_request_id JOIN repositories r ON r.id=pr.repository_id ORDER BY cr.id DESC LIMIT 50"));
    out.put("webhooks",store.q("SELECT id,delivery_id,event_type,action,status,created_at FROM webhook_events ORDER BY id DESC LIMIT 20"));
    out.put("audit",store.q("SELECT * FROM audit_logs ORDER BY id DESC LIMIT 30"));
    return out;
  }
  @GetMapping("/notifications") public List<Map<String,Object>> notifications(){
    return store.q("SELECT * FROM notifications ORDER BY id DESC LIMIT 50");
  }
  @PatchMapping("/notifications/{id}/read") public Map<String,Object> readNotif(@PathVariable long id){
    store.u("UPDATE notifications SET is_read=TRUE WHERE id=?",id); return Map.of("ok",true);
  }
  @GetMapping("/settings") public Map<String,Object> settings(){
    return Map.of(
      "githubTokenConfigured",githubToken!=null&&!githubToken.isBlank(),
      "webhookSecretConfigured",webhookSecret!=null&&!webhookSecret.isBlank(),
      "githubOAuthConfigured",oauthId!=null&&!oauthId.isBlank(),
      "llmConfigured",llmKey!=null&&!llmKey.isBlank(),
      "llmModel",llmModel==null?"":llmModel,
      "mode",(llmKey!=null&&!llmKey.isBlank())?"LLM_ENHANCED":"LOCAL_AGENTS",
      "agents",List.of("Bug Detection","Security","Performance","Code Quality","Test Coverage"),
      "note","Secrets are read from environment variables only and never shown. Without keys the platform runs in honest demo mode: local agents, simulated publish.");
  }
  @PostMapping("/webhooks/github") public ResponseEntity<?> webhook(
      @RequestHeader(value="X-GitHub-Delivery",required=false) String delivery,
      @RequestHeader(value="X-GitHub-Event",required=false) String event,
      @RequestHeader(value="X-Hub-Signature-256",required=false) String signature,
      @RequestBody String payload) throws Exception{
    if(webhookSecret!=null&&!webhookSecret.isBlank()){
      String expected="sha256="+hmac(payload,webhookSecret);
      if(signature==null||!MessageDigestEquals.equals(expected,signature))
        return ResponseEntity.status(401).body(Map.of("error","Invalid webhook signature"));
    }
    String deliveryId=delivery==null?UUID.randomUUID().toString():delivery;
    var existing=store.one("SELECT * FROM webhook_events WHERE delivery_id=?",deliveryId);
    if(existing!=null) return ResponseEntity.ok(Map.of("status","DUPLICATE_IGNORED","deliveryId",deliveryId));
    JsonNode node=json.readTree(payload);
    String action=node.path("action").asText("");
    long eventId=store.insert("INSERT INTO webhook_events(delivery_id,event_type,action,status,payload) VALUES(?,?,?,?,?)",
      deliveryId,event==null?"pull_request":event,action,"RECEIVED",payload);
    Map<String,Object> result=new LinkedHashMap<>(Map.of("status","RECEIVED","eventId",eventId));
    if(List.of("opened","synchronize","reopened").contains(action)&&node.has("pull_request")){
      JsonNode pr=node.path("pull_request"); JsonNode repo=node.path("repository");
      String full=repo.path("full_name").asText("unknown/repo");
      String[] parts=full.split("/");
      long repoId=analysis.upsertRepo(parts[0],parts.length>1?parts[1]:"repo",repo.path("description").asText(""),"Java",repo.path("html_url").asText(""));
      var repoRow=store.one("SELECT auto_review FROM repositories WHERE id=?",repoId);
      long prId=store.insert("INSERT INTO pull_requests(repository_id,number,title,body,author,source_branch,target_branch,state,html_url,diff_text) VALUES(?,?,?,?,?,?,?,?,?,?)",
        repoId,pr.path("number").asInt(),pr.path("title").asText("Webhook PR"),pr.path("body").asText(""),
        pr.path("user").path("login").asText("unknown"),pr.path("head").path("ref").asText(""),
        pr.path("base").path("ref").asText("main"),"OPEN",pr.path("html_url").asText(""),"");
      result.put("pullRequestId",prId);
      boolean auto=repoRow!=null&&Boolean.TRUE.equals(repoRow.get("AUTO_REVIEW"));
      if(auto){
        try{ var imported=analysis.importGithubPr(pr.path("html_url").asText(""));
          long importedId=((Number)imported.get("pullRequestId")).longValue();
          analysis.analyze(importedId);
          result.put("analysisPullRequestId",importedId); result.put("status","ANALYZED");
        }catch(Exception e){ result.put("status","ANALYSIS_PENDING"); result.put("note","Diff fetch failed: "+e.getMessage()); }
      }
      store.notify("Webhook PR "+action,full+" #"+pr.path("number").asInt()+" "+pr.path("title").asText(""),"INFO");
    }
    store.u("UPDATE webhook_events SET status=? WHERE id=?",String.valueOf(result.get("status")),eventId);
    store.audit("github-webhook","EVENT",deliveryId+" "+action);
    return ResponseEntity.ok(result);
  }
  static String hmac(String data,String secret) throws Exception{
    Mac mac=Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(),"HmacSHA256"));
    byte[] raw=mac.doFinal(data.getBytes());
    StringBuilder sb=new StringBuilder();
    for(byte b:raw) sb.append(String.format("%02x",b));
    return sb.toString();
  }
  static class MessageDigestEquals{
    static boolean equals(String a,String b){ return java.security.MessageDigest.isEqual(a.getBytes(),b.getBytes()); }
  }
  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<?> bad(IllegalArgumentException e){ return ResponseEntity.badRequest().body(Map.of("error",e.getMessage())); }
  @ExceptionHandler(IllegalStateException.class)
  public ResponseEntity<?> state(IllegalStateException e){ return ResponseEntity.status(409).body(Map.of("error",e.getMessage())); }
}
