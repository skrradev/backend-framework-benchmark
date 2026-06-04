package com.bench;

import java.sql.SQLException;
import java.time.OffsetDateTime;

import io.agroal.api.AgroalDataSource;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

@Path("/users")
@RunOnVirtualThread
public class UserResource {

	private static final String SELECT_USER =
			"SELECT id, name, email, created_at FROM users WHERE id = ?";

	@Inject
	AgroalDataSource dataSource;

	@GET
	@Path("/{id}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response get(@PathParam("id") long id) throws SQLException {
		try (var connection = dataSource.getConnection();
				var statement = connection.prepareStatement(SELECT_USER)) {
			statement.setLong(1, id);

			try (var rs = statement.executeQuery()) {
				if (!rs.next()) {
					return Response.status(Response.Status.NOT_FOUND).build();
				}

				var createdAt = rs.getObject("created_at", OffsetDateTime.class);
				var user = new User(
						rs.getLong("id"),
						rs.getString("name"),
						rs.getString("email"),
						createdAt.toInstant());
				return Response.ok(user).build();
			}
		}
	}
}
