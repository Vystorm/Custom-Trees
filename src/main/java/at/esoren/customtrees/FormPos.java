package at.esoren.customtrees;

/** Block coordinates in a generated form. */
record FormPos(int x, int y, int z) {
    FormPos add(int dx, int dy, int dz) {
        return new FormPos(x + dx, y + dy, z + dz);
    }
}
