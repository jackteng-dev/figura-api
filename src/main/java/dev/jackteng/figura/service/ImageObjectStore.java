package dev.jackteng.figura.service;
public interface ImageObjectStore {
    void put(String key,byte[] data,String type);
    byte[] get(String key);
    /** Inclusive byte range. Caller must close the returned stream. Never buffers the full object. */
    java.io.InputStream getRange(String key,long start,long end);
    void delete(String key);
}
