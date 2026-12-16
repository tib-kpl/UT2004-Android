/*
 * kd_convexhull.c — McdComputeHull and friends, without qhull.
 *
 * Replaces libMcdConvexCreateHull.a (qhull 2.6, 1998, 186 KB, global-state C)
 * for HANDOVER.md §12 item 4. Written against MEASUREMENT rather than against
 * McdQHullTypes.h's prose: test/hull_probe.sh runs the shipped implementation
 * and checks every claim that header makes, and §8a records what it found. The
 * same probe is this file's acceptance test, because equality is NOT available
 * — the hull reindexes, so a differently indexed but geometrically identical
 * answer is legitimate.
 *
 * WHY NOT VENDOR MODERN QHULL. The adapter is the bulk of the work either way:
 * qhull produces facets, and what Karma needs is a half-edge structure with
 * coplanar facets merged, edges stored twice, grouped by leftFace, wound ACW
 * seen from outside, plus an edgeIndex giving each vertex its outgoing edges,
 * plus sentinels. Building that from qhull's output is most of this file. A
 * self-contained implementation additionally drops a third-party build
 * integration and ~500 KB of source, which matters for §12 item 6 (wasm32 and
 * arm64 as ordinary C).
 *
 * WHAT THIS HAS TO GET RIGHT, and why each one is load-bearing:
 *
 *   - COPLANAR MERGING. A cube is 6 four-sided faces, not 12 triangles. A
 *     triangle-only hull passes Euler and every ring check and is still wrong.
 *   - WINDING, ACW seen from outside. Ring closure and outward normals both
 *     hold for EITHER handedness, so nothing but an explicit test catches it.
 *   - GROUPING BY leftFace. The header also says an edge names "the face on its
 *     right side"; measurement settled that face f's range holds the edges with
 *     leftFace == f.
 *   - THE DEGENERACY CUTOFF. `McdConvexMeshCreateHull` only checks the return
 *     value and yields NULL, so accepting a box the shipped code rejects
 *     invents collision geometry the game never had, and rejecting more removes
 *     geometry it did have. Neither presents as a crash. The cutoff is qhull's
 *     own, from its roundoff model: see prepare().
 *   - ROBUSTNESS ON REAL MESHES. A game mesh's vertices are coplanar to the last
 *     bit of a float. Grown with tolerance tests alone, a hull can see one
 *     point's visible faces as two separate patches, or fold: Unreal II XMP's
 *     static meshes and vehicles failed 133 of 133 that way. Which triangles a
 *     point sees is therefore decided EXACTLY, on the points snapped to a grid
 *     finer than float precision (orient_sign), so the hull under construction
 *     is always exactly convex; tolerances decide only which points join it
 *     and which triangles merge into one face, as they do in qhull.
 *
 * The adjacency this builds is not a load-time curiosity: McdConvexMeshCreateHull
 * stores the whole structure in the geometry object and
 * McdConvexMeshMaximumPointLocal — GJK's support function — hill-climbs it on
 * every query, which per the census is ~685,000 calls per match.
 */
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <float.h>

#include <MeMath.h>
#include <MeMemory.h>
#include <McdQHullTypes.h>

/* ------------------------------------------------------------------ vectors */

typedef struct { double x, y, z; } V3;

static V3   v3(double x, double y, double z) { V3 r; r.x=x; r.y=y; r.z=z; return r; }
static V3   v3sub(V3 a, V3 b) { return v3(a.x-b.x, a.y-b.y, a.z-b.z); }
static double v3dot(V3 a, V3 b) { return a.x*b.x + a.y*b.y + a.z*b.z; }
static V3   v3cross(V3 a, V3 b)
{
    return v3(a.y*b.z - a.z*b.y, a.z*b.x - a.x*b.z, a.x*b.y - a.y*b.x);
}
static double v3len(V3 a) { return sqrt(v3dot(a, a)); }

/* ------------------------------------------------------------ working state */

typedef long long kd_i64;

typedef struct {
    int  v[3];          /* vertex indices, wound ACW seen from outside */
    V3   n;             /* unit outward normal */
    double d;           /* plane offset: dot(n, x) == d on the face */
    double area;        /* twice the area, in grid units: orders merge seeds */
    int  face;          /* merged-face id, assigned in phase 4 */
} Tri;

typedef struct {
    V3  *pt;            /* deduplicated points, snapped to the grid */
    V3  *orig;          /* the same points as given: what the hull outputs */
    kd_i64 (*g)[3];     /* the same points in grid units */
    int  npt;
    Tri *tri;           /* the hull's triangles */
    int  ntri, captri;
    double round;       /* qhull's distance roundoff for this input */
    int *seed;          /* phase 4: each merged face's largest triangle */
} Build;

/* Normal and offset from the grid points: the cross product of grid
 * differences is exact in 64 bits, so its direction agrees with orient_sign. */
static int tri_push(Build *b, int a, int c, int d)
{
    Tri t;
    const kd_i64 *ga = b->g[a], *gc = b->g[c], *gd = b->g[d];
    kd_i64 ux = gc[0] - ga[0], uy = gc[1] - ga[1], uz = gc[2] - ga[2];
    kd_i64 wx = gd[0] - ga[0], wy = gd[1] - ga[1], wz = gd[2] - ga[2];
    V3 n = v3((double)(uy*wz - uz*wy), (double)(uz*wx - ux*wz), (double)(ux*wy - uy*wx));
    double l = v3len(n);
    if (l <= 0.0) return 0;
    if (b->ntri == b->captri) {
        int cap = b->captri ? b->captri * 2 : 64;
        Tri *p = (Tri *)realloc(b->tri, cap * sizeof(Tri));
        if (!p) return 0;
        b->tri = p; b->captri = cap;
    }
    t.v[0] = a; t.v[1] = c; t.v[2] = d;
    t.n = v3(n.x/l, n.y/l, n.z/l);
    t.d = v3dot(t.n, b->pt[a]);
    t.area = l;
    t.face = -1;
    b->tri[b->ntri++] = t;
    return 1;
}

/* The sign of dot((pb - pa) x (pc - pa), pp - pa), exactly: +1 when pp is on
 * the side the triangle (pa, pb, pc) faces. Grid coordinates are at most 2^26
 * in magnitude, so differences are at most 2^27, the cross product's
 * components at most 2^55 and each product of the dot at most 2^82: those are
 * summed in two 64-bit parts, over the high and low 32 bits of the cross
 * product (at most 3 * 2^50 and 3 * 2^59). */
static int orient_sign(const Build *b, int ia, int ib, int ic, int ip)
{
    const kd_i64 *pa = b->g[ia], *pb = b->g[ib], *pc = b->g[ic], *pp = b->g[ip];
    kd_i64 bx = pb[0] - pa[0], by = pb[1] - pa[1], bz = pb[2] - pa[2];
    kd_i64 cx = pc[0] - pa[0], cy = pc[1] - pa[1], cz = pc[2] - pa[2];
    kd_i64 q[3], m[3], hi = 0, lo = 0;
    const kd_i64 two32 = 4294967296LL;
    int k;
    q[0] = pp[0] - pa[0]; q[1] = pp[1] - pa[1]; q[2] = pp[2] - pa[2];
    m[0] = by*cz - bz*cy;
    m[1] = bz*cx - bx*cz;
    m[2] = bx*cy - by*cx;
    for (k = 0; k < 3; k++) {
        kd_i64 mh = m[k] / two32, ml = m[k] - mh * two32;   /* |ml| < 2^32 */
        hi += q[k] * mh;
        lo += q[k] * ml;
    }
    hi += lo / two32;
    lo -= (lo / two32) * two32;                             /* |lo| < 2^32 */
    if (hi) return hi > 0 ? 1 : -1;
    return lo > 0 ? 1 : (lo < 0 ? -1 : 0);
}

/* ------------------------------------------------------------------ phase 1 */
/* qhull's tolerances, and the grid.
 *
 * The shipped qhull is built on floats (REALfloat; its geometry is flds/fstps,
 * and qh_distround's epsilon is 2^-23). Its roundoff for a distance is
 * qh_distround: FLT_EPSILON * (3 * 1.01 * min(sqrt(3) * maxabs, maxsum) + maxabs),
 * from the largest coordinate magnitudes, so it grows with distance from the
 * origin as float error does. With the default 'C-0' that gives the two
 * thresholds used here: a point joins the hull only when it lies more than
 * 4 * DISTround outside it ('Width-outside'; nearer is coplanar), which is also
 * the height below which the initial simplex counts as flat — the measured
 * cutoff, between 1e-6 and 1e-5 for a unit square extruded (§8a) — and
 * neighbouring facets merge when one's centre lies within 2 * DISTround of the
 * other's plane ('centrum premerge').
 *
 * The grid is 2^-26 of the largest coordinate's power of two: finer than
 * float precision at that magnitude, so snapping moves no point by more than
 * float rounding already did. Points that snap together are one point (the
 * shipped code collapses duplicates: a tetrahedron with every vertex doubled
 * comes back V=4). */

static int prepare(Build *b, const MeVector3 *src, int n)
{
    int i, j, k, e;
    double lo[3], hi[3], maxabs = 0.0, maxsum = 0.0, distsum, grid;
    int spread = 0;

    b->pt   = (V3 *)malloc((size_t)n * sizeof(V3));
    b->orig = (V3 *)malloc((size_t)n * sizeof(V3));
    b->g    = (kd_i64 (*)[3])malloc((size_t)n * sizeof *b->g);
    if (!b->pt || !b->orig || !b->g) return 0;
    b->npt = 0;

    for (k = 0; k < 3; k++) lo[k] = hi[k] = src[0][k];
    for (i = 1; i < n; i++)
        for (k = 0; k < 3; k++) {
            if (src[i][k] < lo[k]) lo[k] = src[i][k];
            if (src[i][k] > hi[k]) hi[k] = src[i][k];
        }
    for (k = 0; k < 3; k++) {
        double m = fabs(lo[k]) > fabs(hi[k]) ? fabs(lo[k]) : fabs(hi[k]);
        if (m > maxabs) maxabs = m;
        maxsum += m;
        if (hi[k] > lo[k]) spread = 1;
    }
    if (!spread) return 0;                         /* all points identical */

    distsum = sqrt(3.0) * maxabs;
    if (maxsum < distsum) distsum = maxsum;
    b->round = FLT_EPSILON * (3.0 * distsum * 1.01 + maxabs);

    (void)frexp(maxabs, &e);                       /* maxabs < 2^e */
    grid = ldexp(1.0, e - 26);
    for (i = 0; i < n; i++) {
        kd_i64 q[3];
        for (k = 0; k < 3; k++) q[k] = (kd_i64)floor((double)src[i][k] / grid + 0.5);
        for (j = 0; j < b->npt; j++)
            if (b->g[j][0] == q[0] && b->g[j][1] == q[1] && b->g[j][2] == q[2]) break;
        if (j < b->npt) continue;
        for (k = 0; k < 3; k++) b->g[j][k] = q[k];
        b->pt[j]   = v3((double)q[0] * grid, (double)q[1] * grid, (double)q[2] * grid);
        b->orig[j] = v3(src[i][0], src[i][1], src[i][2]);
        b->npt++;
    }
    return 1;
}

/* ------------------------------------------------------------------ phase 2 */
/* An initial tetrahedron. Failure here is the degeneracy answer: fewer than
 * four points, or all of them within `flat` of a plane or a line, means there
 * is no solid and McdComputeHull returns 0 — which is what the shipped code
 * does ("initial simplex is flat"). */

static int initial_tetra(Build *b, double flat)
{
    int i, k, ia = 0, ib = 0, ic = -1, id = -1, vt[4];
    double best = -1.0;
    V3 e1, nrm;
    double nl;

    if (b->npt < 4) return 0;

    /* Two points furthest apart along the widest axis, then genuinely furthest. */
    for (i = 1; i < b->npt; i++) {
        if (b->pt[i].x < b->pt[ia].x) ia = i;
        if (b->pt[i].x > b->pt[ib].x) ib = i;
    }
    if (ia == ib) return 0;
    for (i = 0; i < b->npt; i++) {
        double dd = v3len(v3sub(b->pt[i], b->pt[ia]));
        if (dd > best) { best = dd; ib = i; }
    }
    if (best <= flat) return 0;

    /* Third: furthest from the line ab. */
    e1 = v3sub(b->pt[ib], b->pt[ia]);
    best = -1.0;
    for (i = 0; i < b->npt; i++) {
        V3 c = v3cross(e1, v3sub(b->pt[i], b->pt[ia]));
        double dd = v3len(c) / v3len(e1);
        if (dd > best) { best = dd; ic = i; }
    }
    if (ic < 0 || best <= flat) return 0;          /* collinear */

    /* Fourth: furthest off the plane abc. */
    nrm = v3cross(e1, v3sub(b->pt[ic], b->pt[ia]));
    nl = v3len(nrm);
    if (nl <= 0.0) return 0;
    nrm = v3(nrm.x/nl, nrm.y/nl, nrm.z/nl);
    best = -1.0;
    for (i = 0; i < b->npt; i++) {
        double dd = fabs(v3dot(nrm, v3sub(b->pt[i], b->pt[ia])));
        if (dd > best) { best = dd; id = i; }
    }
    if (id < 0 || best <= flat) return 0;          /* coplanar / too thin */

    /* Wind both seed triangles outward, then close the tetrahedron. */
    k = orient_sign(b, ia, ib, ic, id);
    if (k == 0) return 0;
    if (k > 0) {
        if (!tri_push(b, ia, ic, ib)) return 0;
    } else {
        if (!tri_push(b, ia, ib, ic)) return 0;
    }
    {
        Tri base = b->tri[0];
        if (!tri_push(b, base.v[0], base.v[2], id)) return 0;
        if (!tri_push(b, base.v[2], base.v[1], id)) return 0;
        if (!tri_push(b, base.v[1], base.v[0], id)) return 0;
    }

    /* qhull's test: the simplex is flat when its centre lies within the
     * roundoff of any face, i.e. when any of its four heights is below `flat`. */
    vt[0] = ia; vt[1] = ib; vt[2] = ic; vt[3] = id;
    for (i = 0; i < 4; i++)
        for (k = 0; k < 4; k++) {
            const Tri *t = &b->tri[i];
            if (vt[k] == t->v[0] || vt[k] == t->v[1] || vt[k] == t->v[2]) continue;
            if (v3dot(t->n, b->pt[vt[k]]) - t->d > -flat) return 0;
        }
    return 1;
}

/* ------------------------------------------------------------------ phase 3 */
/* Incremental hull: for each point clearly outside the current shell, delete
 * every triangle it sees and rebuild a cone from the horizon. "Sees" is
 * orient_sign's exact answer, so the shell stays exactly convex: the triangles
 * one point sees then always form a single patch and the horizon is one loop,
 * whatever the coplanarity, and no cone triangle is degenerate (a horizon edge
 * collinear with the point would put the point in the plane of the triangle
 * it sees). */

/* The triangle holding the directed edge a->c, other than `self`; -1 if none.
 * Every edge of the closed shell has exactly one. */
static int tri_with_edge(const Build *b, int self, int a, int c)
{
    int j, m;
    for (j = 0; j < b->ntri; j++) {
        if (j == self) continue;
        for (m = 0; m < 3; m++)
            if (b->tri[j].v[m] == a && b->tri[j].v[(m + 1) % 3] == c) return j;
    }
    return -1;
}

/* The horizon is one simple loop: each vertex starts one edge, and following
 * the edges from the first returns to it after visiting all of them. */
static int horizon_is_loop(const int *horiz, int nh)
{
    int i, j, steps, cur;
    for (i = 0; i < nh; i++)
        for (j = i + 1; j < nh; j++)
            if (horiz[i * 2] == horiz[j * 2]) return 0;
    cur = horiz[1];
    for (steps = 1; steps < nh && cur != horiz[0]; steps++) {
        for (j = 0; j < nh; j++)
            if (horiz[j * 2] == cur) break;
        if (j == nh) return 0;
        cur = horiz[j * 2 + 1];
    }
    return steps == nh && cur == horiz[0];
}

static int add_points(Build *b, double outside)
{
    int p, i, k, rc = 0, cap = 0;
    int *horiz = NULL;
    char *in = NULL, *done_pt = (char *)calloc((size_t)b->npt, 1);

    if (!done_pt) return 0;
    for (;;) {
        int nh = 0, nin = 0;
        double best = outside;

        /* The point furthest outside the shell goes next, as in qhull, which
         * takes the furthest point of each facet's outside set: a point that
         * lies within `outside` of the shell once the far ones are in counts
         * as on it and never becomes a vertex. */
        p = -1;
        for (i = 0; i < b->npt; i++) {
            int t;
            if (done_pt[i]) continue;
            for (t = 0; t < b->ntri; t++) {
                double dd = v3dot(b->tri[t].n, b->pt[i]) - b->tri[t].d;
                if (dd > best) { best = dd; p = i; }
            }
        }
        if (p < 0) break;
        done_pt[p] = 1;

        if (cap < b->ntri) {
            int c = b->ntri * 2 + 64;
            int *h = (int *)realloc(horiz, (size_t)c * 6 * sizeof(int));
            char *m;
            if (!h) goto done;
            horiz = h;
            if (!(m = (char *)realloc(in, (size_t)c))) goto done;
            in = m;
            cap = c;
        }

        for (i = 0; i < b->ntri; i++) {
            in[i] = orient_sign(b, b->tri[i].v[0], b->tri[i].v[1], b->tri[i].v[2], p) > 0;
            nin += in[i];
        }
        if (!nin) goto done;

        /* Horizon = the seen triangles' directed edges whose neighbour is not
         * seen. Keeping their winding makes the cone come out wound outward. */
        for (i = 0; i < b->ntri; i++) {
            if (!in[i]) continue;
            for (k = 0; k < 3; k++) {
                int a = b->tri[i].v[k], c = b->tri[i].v[(k + 1) % 3];
                int j = tri_with_edge(b, i, c, a);
                if (j < 0 || !in[j]) { horiz[nh * 2] = a; horiz[nh * 2 + 1] = c; nh++; }
            }
        }
        if (nh < 3 || !horizon_is_loop(horiz, nh)) goto done;

        /* Reclaim the seen triangles BEFORE fanning. Without this the array
         * only ever grows, every later scan is quadratic in the accumulated
         * corpses rather than in the live hull, and a 200-point cloud does not
         * finish. Found by the probe hanging, not by reading the code. */
        {
            int w = 0;
            for (i = 0; i < b->ntri; i++)
                if (!in[i]) b->tri[w++] = b->tri[i];
            b->ntri = w;
        }
        for (i = 0; i < nh; i++)
            if (!tri_push(b, horiz[i * 2], horiz[i * 2 + 1], p)) goto done;
    }
    rc = b->ntri >= 4;

done:
    free(horiz); free(in); free(done_pt);
    return rc;
}

/* ------------------------------------------------------------------ phase 4 */
/* Merge coplanar triangles into polygonal faces. This is what makes a cube six
 * quads rather than twelve triangles, and it is not cosmetic: the collision code
 * reads these as polygons. Each face grows from its largest unclaimed triangle
 * across neighbours facing the same way whose centre lies within `merge` of
 * that triangle's plane, and keeps that plane: qhull's centrum test, with the
 * best-conditioned plane of the group as the reference. A mesh's flat faces
 * are flat only to float precision, and an exactly convex shell keeps every
 * such bend as its own triangle until here. */

typedef struct { double area; int t; } Seed;

static int seed_cmp(const void *x, const void *y)
{
    const Seed *a = (const Seed *)x, *c = (const Seed *)y;
    if (a->area != c->area) return a->area < c->area ? 1 : -1;
    return a->t - c->t;
}

static int merge_faces(Build *b, double merge)
{
    int i, k, s, nface = 0;
    Seed *order = (Seed *)malloc((size_t)b->ntri * sizeof(Seed));
    int *queue = (int *)malloc((size_t)b->ntri * sizeof(int));

    b->seed = (int *)malloc((size_t)b->ntri * sizeof(int));
    if (!order || !queue || !b->seed) { free(order); free(queue); return 0; }
    for (i = 0; i < b->ntri; i++) {
        order[i].area = b->tri[i].area;
        order[i].t = i;
        b->tri[i].face = -1;
    }
    qsort(order, (size_t)b->ntri, sizeof(Seed), seed_cmp);

    for (s = 0; s < b->ntri; s++) {
        const Tri *st = &b->tri[order[s].t];
        int nq = 0, head;
        if (st->face >= 0) continue;
        b->tri[order[s].t].face = nface;
        b->seed[nface] = order[s].t;
        queue[nq++] = order[s].t;
        for (head = 0; head < nq; head++) {
            const Tri *t = &b->tri[queue[head]];
            for (k = 0; k < 3; k++) {
                int j = tri_with_edge(b, queue[head], t->v[(k + 1) % 3], t->v[k]);
                Tri *u;
                V3 c;
                if (j < 0) continue;
                u = &b->tri[j];
                if (u->face >= 0 || v3dot(st->n, u->n) <= 0.0) continue;
                c = v3((b->pt[u->v[0]].x + b->pt[u->v[1]].x + b->pt[u->v[2]].x) / 3.0,
                       (b->pt[u->v[0]].y + b->pt[u->v[1]].y + b->pt[u->v[2]].y) / 3.0,
                       (b->pt[u->v[0]].z + b->pt[u->v[1]].z + b->pt[u->v[2]].z) / 3.0);
                if (fabs(v3dot(st->n, c) - st->d) > merge) continue;
                u->face = nface;
                queue[nq++] = j;
            }
        }
        nface++;
    }
    free(order); free(queue);
    return nface;
}

/* ------------------------------------------------------------------ phase 5 */
/* Emit the structure McdQHullTypes.h describes. */

typedef struct { int from, to, face; } DEdge;

static int build_hull(Build *b, int nface, McdConvexHull *out)
{
    int i, j, k, f, ne = 0, nv = b->npt;
    DEdge *ed = NULL;
    int *vremap = NULL, *loop = NULL, *ring = NULL, *vfaces = NULL;
    int nedge_total = b->ntri * 3;
    int rc = 0;

    ed = (DEdge *)malloc((size_t)nedge_total * sizeof(DEdge));
    loop = (int *)malloc((size_t)nedge_total * 2 * sizeof(int));
    ring = (int *)malloc((size_t)nedge_total * sizeof(int));
    vremap = (int *)malloc((size_t)nv * sizeof(int));
    vfaces = (int *)malloc((size_t)nv * sizeof(int));
    if (!ed || !loop || !ring || !vremap || !vfaces) goto done;

    /* How many faces each vertex lies on, counted to three. A vertex on only
     * two lies on the edge between them, not at a corner: qhull drops it as
     * redundant, and so does this, leaving it out of both rings. */
    for (i = 0; i < nv; i++) {
        int f1 = -1, f2 = -1, n = 0;
        for (j = 0; j < b->ntri && n < 3; j++) {
            int tf = b->tri[j].face;
            if (b->tri[j].v[0] != i && b->tri[j].v[1] != i && b->tri[j].v[2] != i) continue;
            if (tf == f1 || tf == f2) continue;
            if (n == 0) f1 = tf; else if (n == 1) f2 = tf;
            n++;
        }
        vfaces[i] = n;
    }

    /* Boundary of each merged face: directed edges of its triangles whose
     * reverse is NOT also in the same face. Chained into one closed ring, which
     * inherits the triangles' outward winding — i.e. ACW seen from outside. */
    for (f = 0; f < nface; f++) {
        int nb = 0, nr = 0, nk = 0;
        for (i = 0; i < b->ntri; i++) {
            if (b->tri[i].face != f) continue;
            for (k = 0; k < 3; k++) {
                int a = b->tri[i].v[k], c = b->tri[i].v[(k + 1) % 3];
                int interior = 0;
                for (j = 0; j < b->ntri && !interior; j++) {
                    int m;
                    if (b->tri[j].face != f || j == i) continue;
                    for (m = 0; m < 3; m++)
                        if (b->tri[j].v[m] == c && b->tri[j].v[(m + 1) % 3] == a) {
                            interior = 1; break;
                        }
                }
                if (!interior) { loop[nb * 2] = a; loop[nb * 2 + 1] = c; nb++; }
            }
        }
        if (nb < 3) goto done;

        /* Chain: each edge's `to` is the next edge's `from`. */
        {
            int cur = loop[0], first = loop[0], used = 0;
            while (used < nb) {
                int found = -1;
                for (i = 0; i < nb; i++)
                    if (loop[i * 2] == cur && loop[i * 2 + 1] >= 0) { found = i; break; }
                if (found < 0) goto done;              /* boundary is not a ring */
                ring[nr++] = cur;
                cur = loop[found * 2 + 1];
                loop[found * 2 + 1] = -1;              /* consumed */
                used++;
            }
            if (cur != first) goto done;               /* did not close */
        }
        for (i = 0; i < nr; i++)
            for (j = i + 1; j < nr; j++)
                if (ring[i] == ring[j]) goto done;     /* the face touches itself */
        for (i = 0; i < nr; i++)
            if (vfaces[ring[i]] != 2) ring[nk++] = ring[i];
        if (nk < 3) goto done;
        for (i = 0; i < nk; i++) {
            ed[ne].from = ring[i];
            ed[ne].to   = ring[(i + 1) % nk];
            ed[ne].face = f;
            ne++;
        }
    }

    /* Drop vertices no face uses (interior points), and renumber. */
    for (i = 0; i < nv; i++) vremap[i] = -1;
    {
        int w = 0;
        for (i = 0; i < ne; i++) {
            if (vremap[ed[i].from] < 0) vremap[ed[i].from] = w++;
        }
        nv = w;
    }
    for (i = 0; i < ne; i++) {
        ed[i].from = vremap[ed[i].from];
        ed[i].to   = vremap[ed[i].to];
        if (ed[i].from < 0 || ed[i].to < 0) goto done;
    }

    /* Allocate: one extra face and vertex for the sentinels. */
    out->numVertex = nv;
    out->numFace   = nface;
    out->numEdge   = ne;
    out->vertex    = (McdCnvVertex *)MeMemoryAPI.create((nv + 1) * sizeof(McdCnvVertex));
    out->face      = (McdCnvFace *)  MeMemoryAPI.create((nface + 1) * sizeof(McdCnvFace));
    out->edge      = (McdCnvEdge *)  MeMemoryAPI.create(ne * sizeof(McdCnvEdge));
    out->edgeIndex = (int *)         MeMemoryAPI.create(ne * sizeof(int));
    if (!out->vertex || !out->face || !out->edge || !out->edgeIndex) goto done;

    for (i = 0; i < b->npt; i++) {
        if (vremap[i] < 0) continue;
        out->vertex[vremap[i]].position[0] = (MeReal)b->orig[i].x;
        out->vertex[vremap[i]].position[1] = (MeReal)b->orig[i].y;
        out->vertex[vremap[i]].position[2] = (MeReal)b->orig[i].z;
    }

    /* Faces: the normal of the face's seed triangle, firstEdge from the edge
     * order above (edges were emitted face by face, so ranges are already
     * contiguous and ascending). */
    for (f = 0; f < nface; f++) {
        const Tri *owner = &b->tri[b->seed[f]];
        out->face[f].normal[0] = (MeReal)owner->n.x;
        out->face[f].normal[1] = (MeReal)owner->n.y;
        out->face[f].normal[2] = (MeReal)owner->n.z;
        out->face[f].firstEdge = -1;
    }
    for (i = 0; i < ne; i++)
        if (out->face[ed[i].face].firstEdge < 0) out->face[ed[i].face].firstEdge = i;
    out->face[nface].firstEdge = ne;               /* sentinel */
    out->face[nface].normal[0] = out->face[nface].normal[1] =
        out->face[nface].normal[2] = (MeReal)0;

    /* Edges. leftFace is the face whose ring the edge belongs to — measured, see
     * §8a — and rightFace is the face across it, found via the reverse edge. */
    for (i = 0; i < ne; i++) {
        V3 a, c;
        double len;
        out->edge[i].fromVert  = ed[i].from;
        out->edge[i].toVert    = ed[i].to;
        out->edge[i].leftFace  = ed[i].face;
        out->edge[i].rightFace = -1;
        for (j = 0; j < ne; j++)
            if (ed[j].from == ed[i].to && ed[j].to == ed[i].from) {
                out->edge[i].rightFace = ed[j].face; break;
            }
        if (out->edge[i].rightFace < 0) goto done;  /* not a closed surface */
        a = v3(out->vertex[ed[i].from].position[0],
               out->vertex[ed[i].from].position[1],
               out->vertex[ed[i].from].position[2]);
        c = v3(out->vertex[ed[i].to].position[0],
               out->vertex[ed[i].to].position[1],
               out->vertex[ed[i].to].position[2]);
        len = v3len(v3sub(c, a));
        out->edge[i].invLength = (MeReal)(len > 0.0 ? 1.0 / len : 0.0);
    }

    /* edgeIndex: each vertex's OUTGOING edges, grouped contiguously, with the
     * sentinel. McdCnvVertexGetNeighbor reads this and GJK hill-climbs it, so
     * what matters is that every outgoing edge appears exactly once under its
     * own vertex. */
    {
        int *cnt = (int *)calloc((size_t)nv + 1, sizeof(int));
        int *fill;
        if (!cnt) goto done;
        for (i = 0; i < ne; i++) cnt[out->edge[i].fromVert]++;
        out->vertex[0].firstEdgeIndex = 0;
        for (i = 1; i <= nv; i++)
            out->vertex[i].firstEdgeIndex = out->vertex[i - 1].firstEdgeIndex + cnt[i - 1];
        fill = (int *)calloc((size_t)nv, sizeof(int));
        if (!fill) { free(cnt); goto done; }
        for (i = 0; i < ne; i++) {
            int v = out->edge[i].fromVert;
            out->edgeIndex[out->vertex[v].firstEdgeIndex + fill[v]] = i;
            fill[v]++;
        }
        free(cnt); free(fill);
        out->vertex[nv].firstEdgeIndex = ne;       /* sentinel */
    }
    rc = 1;

done:
    free(ed); free(loop); free(ring); free(vremap); free(vfaces);
    if (!rc) {
        if (out->vertex)    MeMemoryAPI.destroy(out->vertex);
        if (out->face)      MeMemoryAPI.destroy(out->face);
        if (out->edge)      MeMemoryAPI.destroy(out->edge);
        if (out->edgeIndex) MeMemoryAPI.destroy(out->edgeIndex);
        memset(out, 0, sizeof *out);
    }
    return rc;
}

/* --------------------------------------------------------------- public API */

int McdComputeHull(McdConvexHull *cnv, int numpoints, const MeVector3 *points)
{
    Build b;
    int nface, rc = 0;

    if (!cnv || !points || numpoints < 4) {
        if (cnv) memset(cnv, 0, sizeof *cnv);
        return 0;
    }
    memset(cnv, 0, sizeof *cnv);
    memset(&b, 0, sizeof b);

    /* qhull's thresholds for this input; see prepare(). */
    if (prepare(&b, points, numpoints)) {
        double outside = 4.0 * b.round, merge = 2.0 * b.round;
        if (initial_tetra(&b, outside) && add_points(&b, outside)) {
            nface = merge_faces(&b, merge);
            if (nface >= 4) rc = build_hull(&b, nface, cnv);
        }
    }
    free(b.pt); free(b.orig); free(b.g); free(b.tri); free(b.seed);
    return rc;
}

void McdDeallocateHull(McdConvexHull *cnv)
{
    if (!cnv) return;
    if (cnv->vertex)    MeMemoryAPI.destroy(cnv->vertex);
    if (cnv->face)      MeMemoryAPI.destroy(cnv->face);
    if (cnv->edge)      MeMemoryAPI.destroy(cnv->edge);
    if (cnv->edgeIndex) MeMemoryAPI.destroy(cnv->edgeIndex);
    memset(cnv, 0, sizeof *cnv);
}

/* The shipped library splits construction into measure / allocate / populate so
 * a caller can supply its own storage. Nothing in metoolkit uses the split —
 * McdConvexMesh.o calls McdComputeHull and McdDeallocateHull and nothing else —
 * so these are kept API-compatible by doing the whole job in the sizing step and
 * handing the result over, rather than by reproducing qhull's global state. */
static McdConvexHull g_pending;
static int           g_pending_valid;

int McdComputeHullSizes(McdConvexHull *cnv, int numpoints, const MeVector3 *points)
{
    if (g_pending_valid) { McdDeallocateHull(&g_pending); g_pending_valid = 0; }
    if (!McdComputeHull(&g_pending, numpoints, points)) return 0;
    g_pending_valid = 1;
    cnv->numVertex = g_pending.numVertex;
    cnv->numFace   = g_pending.numFace;
    cnv->numEdge   = g_pending.numEdge;
    return 1;
}

void McdAllocateHull(McdConvexHull *cnv)
{
    /* Storage already belongs to the pending hull; nothing to do. */
    (void)cnv;
}

int McdGetHullData(McdConvexHull *cnv)
{
    if (!g_pending_valid) return 0;
    *cnv = g_pending;
    g_pending_valid = 0;                 /* ownership transfers to the caller */
    memset(&g_pending, 0, sizeof g_pending);
    return 1;
}

void McdGetTriangleHull(McdConvexHull *cnv, const MeVector3 p1,
                        const MeVector3 p2, const MeVector3 p3)
{
    /* A triangle is not a solid, so it has no hull in this structure's sense —
     * McdComputeHull rejects three coplanar points outright (measured). Nothing
     * in metoolkit calls this; zeroing is the honest answer, and it is the one
     * a caller checking numFace will handle. */
    (void)p1; (void)p2; (void)p3;
    if (cnv) memset(cnv, 0, sizeof *cnv);
}

/* ----------------------------------------------------------- the accessors */

int McdCnvFaceGetCount(const McdConvexHull *cnv, int face)
{
    return cnv->face[face + 1].firstEdge - cnv->face[face].firstEdge;
}

const McdCnvEdge *McdCnvFaceGetEdge(const McdConvexHull *cnv, int face, int i)
{
    return &cnv->edge[cnv->face[face].firstEdge + i];
}

int McdCnvFaceGetVertexId(const McdConvexHull *cnv, int face, int i)
{
    return cnv->edge[cnv->face[face].firstEdge + i].fromVert;
}

const McdCnvVertex *McdCnvFaceGetVertex(const McdConvexHull *cnv, int face, int i)
{
    return &cnv->vertex[McdCnvFaceGetVertexId(cnv, face, i)];
}

const MeReal *McdCnvFaceGetVertexPosition(const McdConvexHull *cnv, int face, int i)
{
    return cnv->vertex[McdCnvFaceGetVertexId(cnv, face, i)].position;
}

int McdCnvVertexGetCount(const McdConvexHull *cnv, int vertex)
{
    return cnv->vertex[vertex + 1].firstEdgeIndex - cnv->vertex[vertex].firstEdgeIndex;
}

int McdCnvVertexGetEdgeId(const McdConvexHull *cnv, int vertex, int i)
{
    return cnv->edgeIndex[cnv->vertex[vertex].firstEdgeIndex + i];
}

const McdCnvEdge *McdCnvVertexGetEdge(const McdConvexHull *cnv, int vertex, int i)
{
    return &cnv->edge[McdCnvVertexGetEdgeId(cnv, vertex, i)];
}

int McdCnvVertexGetNeighbor(const McdConvexHull *cnv, int vertex, int i)
{
    return cnv->edge[McdCnvVertexGetEdgeId(cnv, vertex, i)].toVert;
}
