package com.praveen.printel;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.*;
@SpringBootApplication
public class App {
  public static void main(String[] args){ SpringApplication.run(App.class,args); }
  @Bean WebMvcConfigurer cors(){ return new WebMvcConfigurer(){
    public void addCorsMappings(CorsRegistry r){ r.addMapping("/api/**").allowedOriginPatterns("*").allowedMethods("*").allowedHeaders("*"); }
    public void addViewControllers(ViewControllerRegistry r){ r.addViewController("/").setViewName("forward:/index.html"); }
  };}
}
