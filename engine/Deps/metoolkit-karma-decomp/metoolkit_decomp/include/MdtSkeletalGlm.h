#ifndef _MDTSKELETALGLM_H
#define _MDTSKELETALGLM_H
/*=============================================================================
    MdtSkeletalGlm.h — the skeletal joint as Unreal II's GlmLib.dll links it.

    A SECOND REVISION OF MathEngine's MdtSkeletal, BESIDE THE SDK's, NOT INSTEAD OF IT.
    Unreal II (retail, 2003) links Karma into GlmLib.dll, Legend's Golem library, and that copy's
    skeletal joint is a revision no SDK drop carries: it keeps the SINE AND THE COSINE of each half
    limit angle (the SDK's MdtSkeletal keeps the cosine alone) and solves its limits with its own
    MdtBclAddSkeletal. Every SDK build in metoolkit/ (win32, xbox, linux gcc 2.95 / 3.1 / 3.2, the
    x86-64 hx build, macos) and in Unreal II XMP's drop is cos-only; Unreal II's ragdolls were tuned
    on this one. UT2004 uses the SDK's MdtSkeletal, which is untouched — the two never share an
    object, a symbol or a structure (decomp/docs/STATE.md, decomp/proven.txt SKELETAL-GLM-REVISION).

    Recovered from GlmLib.dll's bytes through the generator like every other object here: the
    functions are lifted into lab/glmlib/*.o by decomp/tools/extract_dll_revision.py, Ghidra dumps
    them (lab/outglm1), and decomp/tools/recover.py emits Mdt/MdtSkeletalGlm.c and
    MdtBcl/MdtBclSkeletalGlm.c. This header is the revision's API; its layout below is MEASURED
    from the code (the offsets each setter and the reset store to), not assumed.

    SAME AS THE SDK'S: the constraint header, the options and their values, the tag (9: the shipped
    MdtConstraintDCastSkeletalGlm tests tag 9 exactly as MdtConstraintDCastSkeletal does, so the two
    casts cannot tell the revisions apart — a program that holds both kinds of joint must know which
    it made), MdtSkeletalZeroTwist (it reads and writes the header only, so it serves both), and the
    use of the constraint pool (MdtWorldCreate sizes an element as the largest constraint,
    sizeof(MdtContact): 0x1ec at 32 bits, 0x270 at 64; this structure is 0x194 / 0x208).
=============================================================================*/

#include <Mdt.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct MdtSkeletalGlm MdtSkeletalGlm;
/** MdtSkeletalGlm identifier */
typedef MdtSkeletalGlm *MdtSkeletalGlmID;

/**
 *  GlmLib.dll's skeletal joint. i386 offsets as the shipped code addresses them.
 */
struct MdtSkeletalGlm
{
    /** Common to all constraints (0x000). */
    MdtConstraintHeader head;

    /** One row for all limits, as the SDK's (0x160). */
    MeBool combinedLimits;

    /** Cone limit configuration (0x164). */
    MdtSkeletalConeOption coneOption;

    /** Twist limit configuration (0x168). */
    MdtSkeletalTwistOption twistOption;

    /** Twist limit angle, around x (primary axis): sine and cosine of its half (0x16c, 0x170). */
    MeReal sin_half_twist_limit_angle;
    MeReal cos_half_twist_limit_angle;

    /** Cone limit angle 1, towards y: sine and cosine of its half (0x174, 0x178). */
    MeReal sin_half_cone_limit_angle_1;
    MeReal cos_half_cone_limit_angle_1;

    /** Cone limit angle 2, towards z: sine and cosine of its half (0x17c, 0x180). */
    MeReal sin_half_cone_limit_angle_2;
    MeReal cos_half_cone_limit_angle_2;

    /** Twist limit stiffness and damping (0x184, 0x188). */
    MeReal twist_stiffness;
    MeReal twist_damping;

    /** Cone limit stiffness and damping (0x18c, 0x190). */
    MeReal cone_stiffness;
    MeReal cone_damping;
};

MdtSkeletalGlmID        MEAPI MdtSkeletalGlmCreate(const MdtWorldID w);
void                    MEAPI MdtSkeletalGlmReset(const MdtSkeletalGlmID j);
MdtConstraintID         MEAPI MdtSkeletalGlmQuaConstraint(const MdtSkeletalGlmID j);
MdtSkeletalGlmID        MEAPI MdtConstraintDCastSkeletalGlm(const MdtConstraintID c);

MdtSkeletalConeOption   MEAPI MdtSkeletalGlmGetConeOption(const MdtSkeletalGlmID j);
MeReal                  MEAPI MdtSkeletalGlmGetConePrimaryLimitAngle(const MdtSkeletalGlmID j);
MeReal                  MEAPI MdtSkeletalGlmGetConeSecondaryLimitAngle(const MdtSkeletalGlmID j);
MeReal                  MEAPI MdtSkeletalGlmGetConeStiffness(const MdtSkeletalGlmID j);
MeReal                  MEAPI MdtSkeletalGlmGetConeDamping(const MdtSkeletalGlmID j);
MdtSkeletalTwistOption  MEAPI MdtSkeletalGlmGetTwistOption(const MdtSkeletalGlmID j);
MeReal                  MEAPI MdtSkeletalGlmGetTwistLimitAngle(const MdtSkeletalGlmID j);
MeReal                  MEAPI MdtSkeletalGlmGetTwistStiffness(const MdtSkeletalGlmID j);
MeReal                  MEAPI MdtSkeletalGlmGetTwistDamping(const MdtSkeletalGlmID j);

void                    MEAPI MdtSkeletalGlmSetConeOption(const MdtSkeletalGlmID j, const MdtSkeletalConeOption co);
void                    MEAPI MdtSkeletalGlmSetConePrimaryLimitAngle(const MdtSkeletalGlmID j, const MeReal theta);
void                    MEAPI MdtSkeletalGlmSetConeSecondaryLimitAngle(const MdtSkeletalGlmID j, const MeReal theta);
void                    MEAPI MdtSkeletalGlmSetConeStiffness(const MdtSkeletalGlmID j, const MeReal kp);
void                    MEAPI MdtSkeletalGlmSetConeDamping(const MdtSkeletalGlmID j, const MeReal kd);
void                    MEAPI MdtSkeletalGlmSetTwistOption(const MdtSkeletalGlmID j, const MdtSkeletalTwistOption to);
void                    MEAPI MdtSkeletalGlmSetTwistLimitAngle(const MdtSkeletalGlmID j, const MeReal theta);
void                    MEAPI MdtSkeletalGlmSetTwistStiffness(const MdtSkeletalGlmID j, const MeReal kp);
void                    MEAPI MdtSkeletalGlmSetTwistDamping(const MdtSkeletalGlmID j, const MeReal kd);

/** The solver function MdtSkeletalGlmCreate stores in head.bclFunction (MdtBclAddConstraintFn), declared as
    MdtBcl.h declares the SDK's MdtBclAddSkeletal. */
void                    MEAPI MdtBclAddSkeletalGlm(MdtKeaConstraints *const clist, void *const constraint,
                                                   const MdtKeaTransformation *const tlist,
                                                   MdtKeaBody *const *blist, const void *const params);

#ifdef __cplusplus
}
#endif

#endif
