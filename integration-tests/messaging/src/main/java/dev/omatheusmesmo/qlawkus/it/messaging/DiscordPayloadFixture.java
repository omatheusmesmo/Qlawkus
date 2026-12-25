package dev.omatheusmesmo.qlawkus.it.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import discord4j.common.JacksonResources;
import discord4j.discordjson.json.AllowedMentionsData;
import discord4j.discordjson.json.EmbedData;
import discord4j.discordjson.json.EmbedFieldData;
import discord4j.discordjson.json.EmbedFooterData;
import discord4j.discordjson.json.GatewayData;
import discord4j.discordjson.json.MessageCreateRequest;
import discord4j.gateway.payload.JacksonPayloadReader;
import io.netty.buffer.Unpooled;

/** Reads and writes Discord payloads inside the running application, with the mapper Discord4J uses. */
@PermitAll
@Path("/test/discord")
@Produces(MediaType.TEXT_PLAIN)
public class DiscordPayloadFixture {

    private final ObjectMapper mapper = JacksonResources.create().getObjectMapper();

    @POST
    @Path("event")
    public String event(String payload) throws JsonProcessingException {
        var frame = Unpooled.wrappedBuffer(payload.getBytes(StandardCharsets.UTF_8));
        var event = new JacksonPayloadReader(mapper, false).read(frame).block(Duration.ofSeconds(5));
        return mapper.writeValueAsString(event.getData());
    }

    @POST
    @Path("gateway")
    public String gateway(String payload) throws JsonProcessingException {
        return mapper.writeValueAsString(mapper.readValue(payload, GatewayData.class));
    }

    @GET
    @Path("message")
    public String message() throws JsonProcessingException {
        return mapper.writeValueAsString(MessageCreateRequest.builder()
                .content("Fixture message")
                .allowedMentions(AllowedMentionsData.builder().addParse("users").build())
                .addEmbed(EmbedData.builder()
                        .title("Fixture title")
                        .color(255)
                        .addField(EmbedFieldData.builder().name("Fixture field").value("1").inline(true).build())
                        .footer(EmbedFooterData.builder().text("Fixture footer").build())
                        .build())
                .build());
    }
}
