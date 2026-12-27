package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.ShippingPayloads.PickupStore;
import dev.jackteng.figura.pojo.Result;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** OSM is a location directory, never a shipment provider. The host atomically replaces the input file. */
@Component
public final class PickupCatalog {
    public record Directory(String sourceTime, String attribution, String source, List<PickupStore> stores) {}
    public record Snapshot(Directory directory, Map<String, PickupStore> byId, byte[] gzip) {}
    private final Path path;
    private final ObjectMapper json;
    private BasicFileAttributes seen;
    private Snapshot current;
    private boolean warned;

    public PickupCatalog(@Value("${figura.pickup.path:/tmp/figura-pickup-v1.json}") String path, ObjectMapper json) {
        this.path = Path.of(path);
        this.json = json;
    }

    public synchronized Snapshot snapshot() {
        try {
            var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (seen != null && seen.size() == attrs.size() && seen.lastModifiedTime().equals(attrs.lastModifiedTime())
                    && Objects.equals(seen.fileKey(), attrs.fileKey())) return current;
            if (!attrs.isRegularFile() || attrs.size() > 10_000_000) throw new IOException("invalid snapshot");
            var next = parse(Files.readAllBytes(path));
            if (current != null && Instant.parse(next.directory.sourceTime()).isBefore(Instant.parse(current.directory.sourceTime())))
                throw new IOException("older snapshot");
            current = next;
            seen = attrs;
            warned = false;
        } catch (IOException | RuntimeException e) {
            if (!warned) LoggerFactory.getLogger(PickupCatalog.class).warn("Pickup directory unavailable, keeping last valid snapshot");
            warned = true;
            if (current == null) current = new Snapshot(new Directory(Instant.EPOCH.toString(), "", "", List.of()),Map.of(),new byte[0]);
        }
        return current;
    }

    public Optional<PickupStore> store(String id) {
        return Optional.ofNullable(snapshot().byId.get(id));
    }

    private Snapshot parse(byte[] bytes) throws IOException {
        var data = json.readValue(bytes, Directory.class);
        Instant.parse(data.sourceTime());
        if (data.stores().isEmpty() || data.stores().size() > 30000) throw new IOException("invalid count");
        Map<String,PickupStore> index = new HashMap<>();
        for (var s : data.stores()) {
            if (!Set.of("SEVEN","FAMILY","HILIFE","OK").contains(s.brand()) || s.brandName().isBlank()
                    || s.brandName().length()>20 || s.storeId().length()>32 || s.storeId().isBlank()
                    || s.city().isBlank() || s.city().length()>20 || s.district().isBlank() || s.district().length()>20
                    || !s.address().startsWith(s.city()+s.district()) || s.address().length()>120
                    || s.storeName().length()>40 || s.storeNumber()==null || !s.osmId().matches("[NWR][0-9]{1,18}")
                    || !(s.lat()>21.7 && s.lat()<26.5 && s.lng()>117.8 && s.lng()<122.2)
                    || index.putIfAbsent(s.storeId(),s)!=null) throw new IOException("invalid store");
        }
        var out = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(out)) {
            gzip.write(json.writeValueAsBytes(Result.success(data)));
        }
        return new Snapshot(data, Map.copyOf(index), out.toByteArray());
    }
}
