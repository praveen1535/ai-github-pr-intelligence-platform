package com.praveen.printel;
import java.util.*;
import java.util.regex.*;
public class DiffParser {
  public record AddedLine(int lineNumber,String text){}
  public static class ChangedFile{
    public String path; public int additions,deletions; public String patch="";
    public List<AddedLine> added=new ArrayList<>();
    public boolean isTest(){ String p=path.toLowerCase(); return p.contains("/test/")||p.endsWith("test.java")||p.endsWith("tests.java"); }
    public boolean isJava(){ return path.endsWith(".java"); }
  }
  public static List<ChangedFile> parse(String diff){
    List<ChangedFile> files=new ArrayList<>(); if(diff==null||diff.isBlank()) return files;
    ChangedFile cur=null; int newLine=0; StringBuilder patch=new StringBuilder();
    Pattern hunk=Pattern.compile("@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@");
    for(String line: diff.split("\n",-1)){
      if(line.startsWith("diff --git ")){
        if(cur!=null){cur.patch=patch.toString();files.add(cur);}
        cur=new ChangedFile(); patch=new StringBuilder();
        String[] parts=line.split(" "); cur.path=parts.length>=4?parts[3].replaceFirst("^b/",""):"unknown";
      } else if(cur==null){
        // tolerate raw patch without diff header
        if(line.startsWith("+++ ")){cur=new ChangedFile();cur.path=line.substring(4).trim().replaceFirst("^b/","");patch=new StringBuilder();}
        else continue;
      }
      patch.append(line).append("\n");
      if(line.startsWith("+++ ")&&!line.contains("/dev/null")) cur.path=line.substring(4).trim().replaceFirst("^b/","");
      Matcher m=hunk.matcher(line);
      if(m.find()){ newLine=Integer.parseInt(m.group(1)); continue; }
      if(line.startsWith("+")&&!line.startsWith("+++")){ cur.additions++; cur.added.add(new AddedLine(newLine,line.substring(1))); newLine++; }
      else if(line.startsWith("-")&&!line.startsWith("---")){ cur.deletions++; }
      else if(!line.startsWith("\\")){ newLine++; }
    }
    if(cur!=null){cur.patch=patch.toString();files.add(cur);}
    files.removeIf(f->f.path==null||f.path.isBlank()||f.path.equals("/dev/null"));
    return files;
  }
}
