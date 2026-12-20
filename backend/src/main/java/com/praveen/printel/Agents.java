package com.praveen.printel;
import java.util.*;
import java.util.regex.*;
import com.praveen.printel.DiffParser.*;
/** Five specialised rule-based analysis agents (local AI fallback when no LLM key).
    Each agent inspects added lines only, so findings map to PR lines. */
public class Agents {
  public record Finding(String agent,String category,String title,String severity,String file,int line,
    String description,String impact,String recommendation,double confidence,String evidence){}
  static Finding f(String agent,String cat,String title,String sev,ChangedFile file,AddedLine l,
      String desc,String impact,String rec,double conf){
    return new Finding(agent,cat,title,sev,file.path,l.lineNumber(),desc,impact,rec,conf,l.text().trim());
  }
  static boolean has(String s,String regex){ return Pattern.compile(regex,Pattern.CASE_INSENSITIVE).matcher(s).find(); }

  public static List<Finding> bug(List<ChangedFile> files){
    List<Finding> out=new ArrayList<>();
    for(ChangedFile file:files) for(AddedLine l:file.added){ String s=l.text();
      if(has(s,"\\w+\\s*==\\s*\"|\"\\s*==\\s*\\w+|\\w+\\s*!=\\s*\""))
        out.add(f("Bug Detection","BUG","String compared with == instead of equals()","HIGH",file,l,
          "Reference comparison on strings can fail even when values are equal.","Incorrect branching / auth or status checks may silently fail.","Use Objects.equals(a,b) or a.equals(b) after a null check.",0.92));
      if(has(s,"catch\\s*\\([^)]*\\)\\s*\\{\\s*\\}")||has(s,"catch\\s*\\([^)]*\\)\\s*\\{\\s*//"))
        out.add(f("Bug Detection","BUG","Empty catch block swallows exception","HIGH",file,l,
          "Exception is caught and ignored with no logging or recovery.","Failures become invisible; data inconsistency is hard to debug.","Log with context and rethrow or return a proper error response.",0.95));
      if(has(s,"\\.get\\(\\)\\s*;")&&has(s,"findBy|Optional"))
        out.add(f("Bug Detection","BUG","Optional.get() without presence check","MEDIUM",file,l,
          "Calling get() on an Optional that may be empty throws NoSuchElementException.","Runtime 500 errors for missing records.","Use orElseThrow with a domain exception, or map/orElse.",0.8));
      if(has(s,"new\\s+(FileInputStream|FileReader|BufferedReader|Connection|Statement)\\b")&&!has(s,"try\\s*\\("))
        out.add(f("Bug Detection","BUG","Resource opened without try-with-resources","MEDIUM",file,l,
          "Closeable resource may leak if an exception occurs.","File/connection exhaustion under load.","Wrap in try-with-resources so it always closes.",0.78));
      if(has(s,"\\.equals\\(")&&has(s,"getParameter|request\\.|input|param"))
        out.add(f("Bug Detection","BUG","Possible NullPointerException on external input","MEDIUM",file,l,
          "Method called directly on a value coming from request/input which may be null.","NPE and 500 response for missing input.","Validate input first or use Objects.equals / StringUtils.",0.7));
      if(has(s,"Thread\\.sleep"))
        out.add(f("Bug Detection","BUG","Thread.sleep in request path","LOW",file,l,
          "Blocking sleep ties up a servlet thread.","Throughput drops under concurrency.","Use async processing, scheduling or a proper delay mechanism.",0.85));
    }
    return out;
  }

  public static List<Finding> security(List<ChangedFile> files){
    List<Finding> out=new ArrayList<>();
    for(ChangedFile file:files) for(AddedLine l:file.added){ String s=l.text();
      if(has(s,"(password|secret|api[_-]?key|token)\\s*=\\s*\"[^\"]{4,}\"")&&!has(s,"\\$\\{|getenv|System\\.getProperty"))
        out.add(f("Security","SECURITY","Hardcoded credential / secret in source","CRITICAL",file,l,
          "A secret literal is committed to source control.","Anyone with repo access can use the credential; rotation is painful.","Move to environment variable / secret manager and rotate the exposed value.",0.96));
      if(has(s,"(SELECT|INSERT|UPDATE|DELETE)\\b.*\"\\s*\\+")||has(s,"createQuery\\([^)]*\\+")||has(s,"executeQuery\\([^)]*\\+"))
        out.add(f("Security","SECURITY","SQL built by string concatenation (injection risk)","CRITICAL",file,l,
          "User-influenced values appear concatenated into a query string.","SQL injection can expose or destroy data.","Use parameterised queries / JPA parameters (:name) with setParameter.",0.9));
      if(has(s,"@(Get|Post|Put|Delete|Patch)Mapping")&&!file.patch.contains("@PreAuthorize")&&!file.patch.contains("@Secured"))
        out.add(f("Security","SECURITY","New endpoint without visible authorization check","HIGH",file,l,
          "A REST endpoint is added but no @PreAuthorize/@Secured is present in the diff.","Broken access control if the endpoint is not covered by global rules.","Add method security or confirm the SecurityFilterChain rule covers this path.",0.65));
      if(has(s,"log\\.(info|debug|warn|error)\\([^)]*(password|token|secret|otp)"))
        out.add(f("Security","SECURITY","Sensitive data written to logs","HIGH",file,l,
          "Log statement references a credential/token value.","Secrets leak into log aggregation and backups.","Mask or remove sensitive values from log statements.",0.88));
      if(has(s,"MessageDigest\\.getInstance\\(\"(MD5|SHA-?1)\"\\)"))
        out.add(f("Security","SECURITY","Weak hash algorithm (MD5/SHA-1)","MEDIUM",file,l,
          "MD5/SHA-1 are collision-broken and unsuitable for security.","Forged hashes / cracked passwords.","Use SHA-256+ for integrity, BCrypt/Argon2 for passwords.",0.9));
      if(has(s,"new\\s+ObjectInputStream|readObject\\(\\)"))
        out.add(f("Security","SECURITY","Unsafe Java deserialization","HIGH",file,l,
          "Native deserialization of untrusted data is dangerous.","Remote code execution via gadget chains.","Use JSON with a strict schema instead.",0.85));
    }
    return out;
  }

  public static List<Finding> performance(List<ChangedFile> files){
    List<Finding> out=new ArrayList<>();
    for(ChangedFile file:files){
      boolean inLoop=false;
      for(AddedLine l:file.added){ String s=l.text();
        if(has(s,"for\\s*\\(|\\.forEach\\(|while\\s*\\(")) inLoop=true;
        if(inLoop&&has(s,"repository\\.|Repository\\.|findBy|\\.save\\(|restTemplate\\.|webClient\\."))
          out.add(f("Performance","PERFORMANCE","Database/remote call inside a loop (N+1 pattern)","HIGH",file,l,
            "A repository or remote call appears inside iteration over a collection.","Query count grows linearly; latency explodes with data size.","Batch fetch (findAllById / JOIN FETCH / IN query) or cache lookups.",0.82));
        if(has(s,"findAll\\(\\s*\\)")&&!has(s,"Pageable|Page<"))
          out.add(f("Performance","PERFORMANCE","findAll() without pagination","MEDIUM",file,l,
            "Loading an entire table into memory.","Slow responses and OOM as the table grows.","Use Pageable pagination or a bounded query.",0.8));
        if(has(s,"String\\s+\\w+\\s*\\+=|\\w+\\s*=\\s*\\w+\\s*\\+\\s*\"")&&inLoop)
          out.add(f("Performance","PERFORMANCE","String concatenation inside loop","LOW",file,l,
            "Repeated string concatenation creates many intermediate objects.","GC pressure in hot paths.","Use StringBuilder or String.join / streams.",0.7));
        if(has(s,"FetchType\\.EAGER"))
          out.add(f("Performance","PERFORMANCE","EAGER fetching on JPA association","MEDIUM",file,l,
            "Eager associations are loaded even when not needed.","N+1 queries and heavy payloads.","Prefer LAZY and fetch explicitly where needed.",0.75));
      }
    }
    return out;
  }

  public static List<Finding> quality(List<ChangedFile> files){
    List<Finding> out=new ArrayList<>();
    for(ChangedFile file:files){
      if(file.additions>300) out.add(new Finding("Code Quality","QUALITY","Very large change in one file ("+file.additions+" added lines)","MEDIUM",
        file.path,1,"Large files are hard to review and test.","Review quality drops; defects hide in volume.","Split into smaller classes / PRs with single responsibility.",0.75,file.path));
      for(AddedLine l:file.added){ String s=l.text();
        if(has(s,"TODO|FIXME|XXX"))
          out.add(f("Code Quality","QUALITY","TODO/FIXME left in production code","LOW",file,l,
            "Unfinished work marker added in this PR.","Incomplete behaviour may ship.","Finish it or track it in an issue and reference the ticket.",0.9));
        if(has(s,"System\\.out\\.print"))
          out.add(f("Code Quality","QUALITY","System.out.println instead of logger","LOW",file,l,
            "Console output bypasses log levels and formatting.","Noisy, unstructured production logs.","Use SLF4J logger with appropriate level.",0.92));
        if(has(s,"catch\\s*\\(\\s*(Exception|Throwable)\\s+\\w+\\s*\\)")&&!has(s,"RuntimeException"))
          out.add(f("Code Quality","QUALITY","Catching generic Exception/Throwable","MEDIUM",file,l,
            "Overly broad catch hides programming errors.","Bugs are masked as handled failures.","Catch specific exceptions and handle each deliberately.",0.8));
        if(s.trim().length()>140)
          out.add(f("Code Quality","QUALITY","Very long line ("+s.trim().length()+" chars)","LOW",file,l,
            "Long lines hurt readability in review.","Harder review and diffs.","Break into named variables / chained calls.",0.6));
        if(has(s,"@Autowired\\s*$")||has(s,"@Autowired\\s+private"))
          out.add(f("Code Quality","QUALITY","Field injection with @Autowired","LOW",file,l,
            "Field injection hides dependencies and complicates testing.","Harder unit tests, possible circular deps.","Prefer constructor injection.",0.78));
      }
    }
    return out;
  }

  public static List<Finding> tests(List<ChangedFile> files){
    List<Finding> out=new ArrayList<>();
    Set<String> testNames=new HashSet<>();
    for(ChangedFile file:files) if(file.isTest()) testNames.add(file.path.toLowerCase());
    for(ChangedFile file:files){
      if(!file.isJava()||file.isTest()||file.additions<5) continue;
      String base=file.path.substring(file.path.lastIndexOf('/')+1).replace(".java","").toLowerCase();
      boolean hasTest=testNames.stream().anyMatch(t->t.contains(base));
      boolean logic=has(file.patch,"@(Service|RestController|Controller|Component)")||file.patch.contains("public ");
      if(!hasTest&&logic)
        out.add(new Finding("Test Coverage","TESTING","No test changes for modified class "+base,"HIGH",
          file.path,1,"Production code changed but no matching test file is in this PR.",
          "Regressions ship undetected; reviewers cannot verify behaviour.",
          "Add unit tests for new logic incl. negative/exception cases.",0.8,file.path));
      if(file.patch.contains("@Transactional")&&!hasTest)
        out.add(new Finding("Test Coverage","TESTING","Transactional change without integration test","MEDIUM",
          file.path,1,"Transaction boundary changed with no test coverage in PR.",
          "Rollback/commit behaviour may break silently.",
          "Add an integration test verifying commit and rollback paths.",0.65,file.path));
    }
    for(ChangedFile file:files) if(file.isTest()) for(AddedLine l:file.added){
      if(has(l.text(),"@Disabled|@Ignore"))
        out.add(f("Test Coverage","TESTING","Disabled test added","MEDIUM",file,l,
          "A test is disabled in this PR.","Coverage silently drops.","Fix and re-enable, or delete with justification.",0.9));
      if(has(l.text(),"assertTrue\\(\\s*true\\s*\\)"))
        out.add(f("Test Coverage","TESTING","Meaningless assertion assertTrue(true)","LOW",file,l,
          "Assertion always passes.","False confidence in coverage.","Assert actual behaviour and outputs.",0.95));
    }
    return out;
  }

  public static List<Finding> runAll(List<ChangedFile> files){
    List<Finding> all=new ArrayList<>();
    all.addAll(bug(files)); all.addAll(security(files)); all.addAll(performance(files));
    all.addAll(quality(files)); all.addAll(tests(files));
    // dedupe identical agent+file+line+title
    Map<String,Finding> seen=new LinkedHashMap<>();
    for(Finding x:all) seen.putIfAbsent(x.agent()+"|"+x.file()+"|"+x.line()+"|"+x.title(),x);
    List<Finding> out=new ArrayList<>(seen.values());
    Map<String,Integer> sev=Map.of("CRITICAL",0,"HIGH",1,"MEDIUM",2,"LOW",3);
    out.sort(Comparator.comparingInt(x->sev.getOrDefault(x.severity(),4)));
    return out;
  }

  public record Risk(int overall,String classification,Map<String,Integer> categoryScores,String explanation){}
  public static Risk risk(List<Finding> findings){
    Map<String,Integer> weight=Map.of("CRITICAL",25,"HIGH",12,"MEDIUM",5,"LOW",2);
    int total=findings.stream().mapToInt(x->weight.getOrDefault(x.severity(),2)).sum();
    int overall=Math.min(100,total);
    String cls=overall>=60?"CRITICAL":overall>=35?"HIGH":overall>=15?"MEDIUM":"LOW";
    Map<String,Integer> scores=new LinkedHashMap<>();
    for(String cat:List.of("BUG","SECURITY","PERFORMANCE","QUALITY","TESTING")){
      int d=findings.stream().filter(x->x.category().equals(cat)).mapToInt(x->weight.getOrDefault(x.severity(),2)).sum();
      scores.put(cat,Math.max(0,100-d*2));
    }
    long crit=findings.stream().filter(x->x.severity().equals("CRITICAL")).count();
    long high=findings.stream().filter(x->x.severity().equals("HIGH")).count();
    String expl="Risk "+overall+"/100 ("+cls+") from "+findings.size()+" findings: "+crit+" critical, "+high+
      " high. Weights CRITICAL=25, HIGH=12, MEDIUM=5, LOW=2. Category scores are health scores (100 = clean).";
    return new Risk(overall,cls,scores,expl);
  }

  public static String summary(String title,List<ChangedFile> files,List<Finding> findings,Risk risk){
    int add=files.stream().mapToInt(x->x.additions).sum(), del=files.stream().mapToInt(x->x.deletions).sum();
    List<String> endpoints=new ArrayList<>(), notes=new ArrayList<>();
    for(ChangedFile file:files){
      for(AddedLine l:file.added){
        Matcher m=Pattern.compile("@(Get|Post|Put|Delete|Patch)Mapping\\(\"?([^\") ]*)").matcher(l.text());
        if(m.find()) endpoints.add(m.group(1).toUpperCase()+" "+(m.group(2).isBlank()?file.path:m.group(2)));
      }
      String p=file.path.toLowerCase();
      if(p.endsWith(".sql")||p.contains("migration")) notes.add("Database change: "+file.path);
      if(p.endsWith(".yml")||p.endsWith(".yaml")||p.endsWith(".properties")) notes.add("Configuration change: "+file.path);
      if(p.endsWith("pom.xml")||p.endsWith("build.gradle")) notes.add("Dependency/build change: "+file.path);
      if(file.isTest()) notes.add("Tests updated: "+file.path);
    }
    StringBuilder sb=new StringBuilder();
    sb.append("Objective: ").append(title==null||title.isBlank()?"(untitled PR)":title).append("\n");
    sb.append("Changes: ").append(files.size()).append(" files, +").append(add).append(" / -").append(del).append(" lines.\n");
    sb.append("Modules: ").append(String.join(", ",files.stream().map(x->x.path).limit(8).toList())).append(files.size()>8?" …":"").append("\n");
    if(!endpoints.isEmpty()) sb.append("New/changed endpoints: ").append(String.join(", ",endpoints)).append("\n");
    if(!notes.isEmpty()) sb.append(String.join("\n",notes)).append("\n");
    sb.append("Review: ").append(findings.size()).append(" findings, risk ").append(risk.overall())
      .append("/100 (").append(risk.classification()).append("). ");
    findings.stream().filter(x->x.severity().equals("CRITICAL")||x.severity().equals("HIGH")).limit(3)
      .forEach(x->sb.append("Key concern: ").append(x.title()).append(" in ").append(x.file()).append(". "));
    if(findings.isEmpty()) sb.append("No issues detected by the five agents.");
    return sb.toString();
  }
}
