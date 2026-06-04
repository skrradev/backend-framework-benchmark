package com.bench.springmvc;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BenchmarkController {

	private final JdbcClient jdbcClient;

	public BenchmarkController(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@GetMapping("/hello")
	public Hello hello() {
		return new Hello("hello");
	}

	@GetMapping("/users/{id}")
	public ResponseEntity<User> user(@PathVariable long id) {
		Optional<User> user = jdbcClient
				.sql("SELECT id, name, email, created_at FROM users WHERE id = ?")
				.param(id)
				.query(BenchmarkController::mapUser)
				.optional();

		return user.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
	}

	private static User mapUser(ResultSet rs, int rowNum) throws SQLException {
		OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
		return new User(
				rs.getLong("id"),
				rs.getString("name"),
				rs.getString("email"),
				createdAt.toInstant());
	}

	public record Hello(String message) {
	}

	public record User(long id, String name, String email, Instant createdAt) {
	}
}
