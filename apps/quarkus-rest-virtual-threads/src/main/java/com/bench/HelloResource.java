package com.bench;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

@Path("/hello")
@RunOnVirtualThread
public class HelloResource {

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public Hello hello() {
		return new Hello("hello");
	}

	public record Hello(String message) {
	}
}
