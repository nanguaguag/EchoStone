#include <sys/types.h>
#include <stdio.h>
#include "sqlite-vec.c"

// Compile only the portable distance kernel. No global SQLite extension registration.
float echo_cosine(const float *left, const float *right, size_t dimensions) {
    return distance_cosine_float(left, right, &dimensions);
}
