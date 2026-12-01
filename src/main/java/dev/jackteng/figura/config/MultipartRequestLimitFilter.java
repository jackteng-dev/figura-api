package dev.jackteng.figura.config;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.*;

/** Reject multipart bodies before Spring Security can cause any parameter/part parsing. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MultipartRequestLimitFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        String type=request.getContentType();
        if(type==null||!type.toLowerCase(Locale.ROOT).startsWith("multipart/")){chain.doFilter(request,response);return;}
        var lengths=Collections.list(request.getHeaders("Content-Length"));
        if(request.getHeader("Transfer-Encoding")!=null||lengths.size()!=1||!lengths.get(0).matches("[0-9]+")){
            response.sendError(411,"Multipart requests require Content-Length");return;
        }
        long length;
        try{length=Long.parseLong(lengths.get(0));}catch(NumberFormatException e){response.sendError(413);return;}
        String path=request.getRequestURI().substring(request.getContextPath().length());
        boolean model="POST".equals(request.getMethod())&&path.matches("/api/admin/products/[^/;]+/models");
        if(length>(model?16L:6L)*1048576){response.sendError(413);return;}
        chain.doFilter(request,response);
    }
}
