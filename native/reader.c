#include <jni.h>
#include "llama.h"
#ifndef _WIN32
extern void *dlopen(const char*,int);
extern void *dlsym(void*,const char*);
extern int setenv(const char*,const char*,int);
#endif
typedef struct { JNIEnv *e; jobject obj; jmethodID event; } Target;
static void send(Target *t,int type,int n,int total,const char *buf) {
    JNIEnv *e=t->e;
    jbyteArray bytes=NULL;
    if(buf){
        bytes=(*e)->NewByteArray(e,n);
        if(!bytes)return;
        (*e)->SetByteArrayRegion(e,bytes,0,n,(const jbyte*)buf);
    }
    (*e)->CallVoidMethod(e,t->obj,t->event,type,n,total,bytes);
    if(bytes)(*e)->DeleteLocalRef(e,bytes);
}
static bool progress(float x,void *u){
    send(u,2,(int)(100*x),100,NULL);
    return true;
}
static void quiet(enum ggml_log_level l,const char *s,void *u){(void)l;(void)s;(void)u;}
static int read_cards(Target *t,const char *dir,const char *file,const char *prompt,int size,int k){
    llama_log_set(quiet,NULL);
    send(t,1,k,0,NULL);
    ggml_backend_load_all_from_path(dir);
    if(!ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU))return 11;
    ggml_backend_dev_t selected[2]={NULL,NULL};
#ifndef _WIN32
    if(k<2){
        if(k==0){
            setenv("ADSP_LIBRARY_PATH",dir,1);
            setenv("CDSP_LIBRARY_PATH",dir,1);
            setenv("GGML_HEXAGON_NDEV","1",1);
        }
        void *so=dlopen(k?"libxjopencl.so":"libxjhexagon.so",2);
        if(!so)return 12;
        ggml_backend_reg_t (*reg)(void)=(void*)dlsym(so,k?"ggml_backend_opencl_reg":"ggml_backend_hexagon_reg");
        if(!reg)return 13;
        ggml_backend_reg_t r=reg();
        if(!r)return 14;
        ggml_backend_register(r);
        selected[0]=ggml_backend_dev_by_name(k?"GPUOpenCL":"HTP0");
        if(!selected[0])return 15;
    }
#endif
    llama_backend_init();
    struct llama_model_params mp=llama_model_default_params();
    mp.devices=selected;mp.n_gpu_layers=k<2?99:0;
    mp.progress_callback=progress;mp.progress_callback_user_data=t;
    send(t,2,0,100,NULL);
    struct llama_model *model=llama_model_load_from_file(file,mp);
    if(!model)return 21;
    const struct llama_vocab *v=llama_model_get_vocab(model);
    llama_token ids[12288];
    int n=llama_tokenize(v,prompt,size,ids,12288,true,true);
    if(n<=0||n>11776)return 22;
    struct llama_context_params cp=llama_context_default_params();
    cp.n_ctx=n<=2048?4096:(n<=6144?8192:12288);
    cp.n_batch=256;cp.n_ubatch=128;cp.n_threads=4;cp.n_threads_batch=4;
    send(t,3,n,cp.n_ctx,NULL);
    struct llama_context *ctx=llama_init_from_model(model,cp);
    if(!ctx)return 23;
    for(int i=0;i<n;){
        int m=n-i>128?128:n-i;
        send(t,4,i,n,NULL);
        if(llama_decode(ctx,llama_batch_get_one(ids+i,m)))return 24;
        i+=m;
    }
    send(t,5,n,n,NULL);
    struct llama_sampler *sm=llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(sm,llama_sampler_init_penalties(llama_vocab_n_tokens(v),64,1.08f,0,0));
    llama_sampler_chain_add(sm,llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sm,llama_sampler_init_top_p(.92f,1));
    llama_sampler_chain_add(sm,llama_sampler_init_temp(.58f));
    llama_sampler_chain_add(sm,llama_sampler_init_dist(0xffffffff));
    int limit=cp.n_ctx-n-1;
    if(limit>1900)limit=1900;
    for(int i=0;i<limit;i++){
        llama_token id=llama_sampler_sample(sm,ctx,-1);
        if(llama_vocab_is_eog(v,id))return 0;
        char part[8192];
        int len=llama_token_to_piece(v,id,part,sizeof part,0,true);
        if(len<0)return 25;
        if(len)send(t,6,len,0,part);
        if(llama_decode(ctx,llama_batch_get_one(&id,1)))return 26;
    }
    return 27;
}
// One request per private worker process. Android reclaims the entire runtime on unbind.
JNIEXPORT jint JNICALL Java_studio_xingjian_tarot_ReaderService_readCards(JNIEnv *e,jobject obj,jstring dir,jstring file,jbyteArray input,jint k){
    Target t={e,obj,(*e)->GetMethodID(e,(*e)->GetObjectClass(e,obj),"event","(III[B)V")};
    if(!t.event)return 10;
    const char *d=(*e)->GetStringUTFChars(e,dir,0),*p=(*e)->GetStringUTFChars(e,file,0);
    int n=(*e)->GetArrayLength(e,input);
    jbyte *data=(*e)->GetByteArrayElements(e,input,NULL);
    if(!data||!d||!p)return 28;
    int rc=read_cards(&t,d,p,(const char*)data,n,k);
    (*e)->ReleaseByteArrayElements(e,input,data,JNI_ABORT);
    (*e)->ReleaseStringUTFChars(e,file,p);(*e)->ReleaseStringUTFChars(e,dir,d);
    return rc;
}

