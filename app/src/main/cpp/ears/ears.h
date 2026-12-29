#pragma once
void * ears_open(const char * model);
void ears_close(void * h);
/** Listens to [n] samples (16 kHz, one channel). 0 = done. */
int ears_hear(void * h, const float * pcm, int n, int threads);
/** Where [text] is in what was heard: for each piece its id, start in seconds and how much likelier the sound makes it (as a logarithm; 0 = not at all); one more start = the end. Returns the number of pieces. */
int ears_find(void * h, int n, const char * lang, const char * text, int threads, int most, int * ids, float * start, float * gain);
const char * ears_token(void * h, int id);
