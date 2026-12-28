package com.codechallenge.auth.api;

import java.util.List;

public record Page<T>(List<T> items, String nextCursor) {}
