package com.praveen.printel;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
class AgentsTests {
  static final String BAD="""
diff --git a/src/main/java/com/app/TaskController.java b/src/main/java/com/app/TaskController.java
--- a/src/main/java/com/app/TaskController.java
+++ b/src/main/java/com/app/TaskController.java
@@ -10,3 +10,12 @@
 public class TaskController {
+    private String apiKey = "sk-live-123456789";
+    @GetMapping("/search")
+    public List<Task> search(String status) {
+        String sql = "SELECT * FROM tasks WHERE status='" + status + "'";
+        if (status == "OPEN") { System.out.println("x"); }
+        for (Task t : repo.findAll()) { repo.findById(t.getId()); }
+        try { run(); } catch (Exception e) {}
+        return repo.findAll();
+    }
 }
""";
  @Test void parsesDiffFilesAndLines(){
    var files=DiffParser.parse(BAD);
    assertEquals(1,files.size());
    assertEquals("src/main/java/com/app/TaskController.java",files.get(0).path);
    assertTrue(files.get(0).additions>=8);
    assertEquals(11,files.get(0).added.get(0).lineNumber());
  }
  @Test void agentsFindCriticalSecurityAndBugs(){
    var findings=Agents.runAll(DiffParser.parse(BAD));
    assertTrue(findings.stream().anyMatch(f->f.severity().equals("CRITICAL")&&f.title().contains("Hardcoded")));
    assertTrue(findings.stream().anyMatch(f->f.title().contains("SQL")));
    assertTrue(findings.stream().anyMatch(f->f.title().contains("String compared")));
    assertTrue(findings.stream().anyMatch(f->f.title().contains("Empty catch")));
    assertTrue(findings.stream().anyMatch(f->f.category().equals("PERFORMANCE")));
    assertTrue(findings.stream().anyMatch(f->f.category().equals("TESTING")));
    assertTrue(findings.stream().allMatch(f->f.line()>0&&!f.recommendation().isBlank()&&f.confidence()>0));
  }
  @Test void riskScoringAndSummary(){
    var files=DiffParser.parse(BAD);
    var findings=Agents.runAll(files);
    var risk=Agents.risk(findings);
    assertTrue(risk.overall()>=35);
    assertTrue(risk.categoryScores().get("SECURITY")<100);
    String s=Agents.summary("Task search",files,findings,risk);
    assertTrue(s.contains("Task search")&&s.contains("risk"));
  }
  @Test void cleanCodeWithTestsScoresLow(){
    String clean="""
diff --git a/src/main/java/com/app/ChatService.java b/src/main/java/com/app/ChatService.java
--- a/src/main/java/com/app/ChatService.java
+++ b/src/main/java/com/app/ChatService.java
@@ -1,2 +1,8 @@
+@Service
+public class ChatService {
+    public Answer ask(ChatRequest req) { return Answer.from(repo.findById(req.id())); }
+}
diff --git a/src/test/java/com/app/ChatServiceTest.java b/src/test/java/com/app/ChatServiceTest.java
--- a/src/test/java/com/app/ChatServiceTest.java
+++ b/src/test/java/com/app/ChatServiceTest.java
@@ -1,2 +1,6 @@
+class ChatServiceTest { @Test void works() { assertEquals(1, 1); } }
""";
    var findings=Agents.runAll(DiffParser.parse(clean));
    assertTrue(Agents.risk(findings).overall()<15, findings.toString());
  }
  @Test void dedupesFindings(){
    var findings=Agents.runAll(DiffParser.parse(BAD));
    long distinct=findings.stream().map(f->f.agent()+f.file()+f.line()+f.title()).distinct().count();
    assertEquals(findings.size(),distinct);
  }
}
