package dev.jackteng.figura.service;

import java.util.*;

/** Paragraph boundaries are preferred; long paragraphs split by Unicode code points. */
public final class AiChunks {
    private AiChunks() {}
    public static List<String> split(String text) {
        if(text==null||text.isBlank())return List.of();
        var out=new ArrayList<String>();StringBuilder chunk=new StringBuilder();
        for(String paragraph:text.replace("\r\n","\n").split("\\n\\s*\\n")) {
            String rest=paragraph.strip();
            while(!rest.isEmpty()) {
                int size=rest.codePointCount(0,rest.length());
                if(chunk.length()>0&&chunk.codePointCount(0,chunk.length())+2+size>600){out.add(chunk.toString());chunk.setLength(0);}
                if(size>600){int end=rest.offsetByCodePoints(0,600);out.add(rest.substring(0,end));rest=rest.substring(end);}
                else {if(chunk.length()>0)chunk.append("\n\n");chunk.append(rest);rest="";}
            }
        }
        if(chunk.length()>0)out.add(chunk.toString());return List.copyOf(out);
    }
}
