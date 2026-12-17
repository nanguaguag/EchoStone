#include <math.h>
#include <sys/types.h>
#include <stdio.h>
#include "sqlite-vec.c"

// Compile only the portable distance kernel. No global SQLite extension registration.
float echo_cosine(const float *left, const float *right, size_t dimensions) {
    if (!left || !right || dimensions == 0) return 1.0f;
    double norm_a = 0.0, norm_b = 0.0;
    for (size_t i = 0; i < dimensions; ++i) {
        norm_a += (double)left[i] * (double)left[i];
        norm_b += (double)right[i] * (double)right[i];
    }
    if (!isfinite(norm_a) || !isfinite(norm_b) || norm_a <= 0.0 || norm_b <= 0.0) return 1.0f;
    float d = distance_cosine_float(left, right, &dimensions);
    if (!isfinite(d)) return 1.0f;
    if (d < 0.0f) return 0.0f;
    if (d > 2.0f) return 2.0f;
    return d;
}
