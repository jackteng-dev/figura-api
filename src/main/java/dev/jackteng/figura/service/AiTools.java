package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Only these server-owned report names and parameters can reach a report service. */
public final class AiTools {
    private AiTools() {}
    public record Tool(String name,Map<String,Object> params) {
        public String permission(){return "reports."+(name.startsWith("report:")?name.substring(7):name);}
        public String endpoint(){return "/api/admin/reports/"+(name.startsWith("report:")?name.substring(7):name);}
    }
    public static Tool validate(JsonNode output) {
        AiModelOutput.validate(output,AiModelOutput.TOOL);String name=output.path("tool").asText();var p=output.path("params");
        if(name.equals("low-stock")) {if(p.has("from")||p.has("to"))throw new IllegalArgumentException();return new Tool(name,Map.of("threshold",p.path("threshold").asInt(3)));}
        if(!name.equals("sales")&&!(name.startsWith("report:")&&CommerceReportService.NAMES.contains(name.substring(7))))throw new IllegalArgumentException();
        if(p.has("threshold"))throw new IllegalArgumentException();
        // Defaults are materialized and audited so replay never shifts the reporting window.
        LocalDate from,to;
        try {from=p.has("from")?LocalDate.parse(p.path("from").asText()):LocalDate.now().minusDays(29);to=p.has("to")?LocalDate.parse(p.path("to").asText()):LocalDate.now();}
        catch(DateTimeException e){throw new IllegalArgumentException("Invalid tool parameters");}
        long days=ChronoUnit.DAYS.between(from,to);
        if(from.getYear()<1000||to.getYear()>9998||days<0||days+1>366)throw new IllegalArgumentException();
        return new Tool(name,Map.of("from",from.toString(),"to",to.toString()));
    }
}
