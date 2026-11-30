package dev.jackteng.figura.service;

import dev.jackteng.figura.pojo.CustomUserDetails;
import java.util.*;

/** A new import type supplies one handler; job orchestration never writes a business table. */
public interface ImportRowHandler {
    String type();
    String permission();
    List<String> headers();
    Map<String,String> normalize(Map<String,String> input);
    String key(Map<String,String> row);
    void references(Map<String,String> row);
    Object current(Map<String,String> row);
    default Map<String,Object> proposed(Map<String,String> row,Object current) {return new LinkedHashMap<>(row);}
    Object apply(Map<String,String> row,String requestId,String note,CustomUserDetails actor);
}
