#pragma once
/** How much sound is taken apart at a time: 512 steps of 1024. The first and last 32 steps miss their neighbours and are better taken from the next piece. */
#define SPLIT_FRAMES (512 * 1024)
void * split_open(const char * voice, const char * music);
void split_close(void * h);
/** [pcm]: SPLIT_FRAMES stereo frames; [out]: only the voice in them. What is left after taking it off is the music. */
void split_run(void * h, const float * pcm, float * out, int threads);
