package com.github.yildizmy.degradation;

import com.github.yildizmy.security.UserDetailsImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class UserDetailsCache {

    private final DegradationConfig config;
    private final Map<String, CachedUserDetails> cache = new ConcurrentHashMap<>();

    public UserDetailsCache(DegradationConfig config) {
        this.config = config;
    }

    public void put(String username, UserDetails userDetails) {
        if (!(userDetails instanceof UserDetailsImpl impl)) {
            return;
        }
        CachedUserDetails cached = new CachedUserDetails(
                impl.getId(),
                impl.getUsername(),
                impl.getPassword(),
                impl.getFirstName(),
                impl.getLastName(),
                impl.getAuthorities().stream()
                        .map(a -> a.getAuthority())
                        .toList(),
                System.currentTimeMillis()
        );
        cache.put(username, cached);
    }

    public UserDetails get(String username) {
        CachedUserDetails cached = cache.get(username);
        if (cached == null) {
            return null;
        }

        long age = System.currentTimeMillis() - cached.cachedAt();
        if (age > Duration.ofSeconds(config.getCacheTtlSeconds()).toMillis()) {
            cache.remove(username);
            return null;
        }

        List<SimpleGrantedAuthority> authorities = cached.authorities().stream()
                .map(SimpleGrantedAuthority::new)
                .toList();

        return new UserDetailsImpl(
                cached.id(),
                cached.username(),
                cached.password(),
                cached.firstName(),
                cached.lastName(),
                authorities
        );
    }

    public void invalidate(String username) {
        cache.remove(username);
    }

    public void clear() {
        cache.clear();
    }

    private record CachedUserDetails(
            Long id,
            String username,
            String password,
            String firstName,
            String lastName,
            List<String> authorities,
            long cachedAt
    ) {}
}
