#pragma once
// Minimal ELF/Android stand-in for the header dropped from upstream master.
// Dobby's common headers already provide ALIGN_FLOOR and CpuFeatures users
// (x86-only) are not part of the arm64 build.
#include "dobby/common.h"
