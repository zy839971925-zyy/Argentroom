#include <openssl/evp.h>
#include <stddef.h>
void *ar_sha_create(void){EVP_MD_CTX *c=EVP_MD_CTX_new();if(c&&EVP_DigestInit_ex(c,EVP_sha256(),NULL)!=1){EVP_MD_CTX_free(c);return NULL;}return c;}
int ar_sha_update(void *ctx,const void *data,size_t n){return EVP_DigestUpdate((EVP_MD_CTX*)ctx,data,n);}
int ar_sha_final(void *ctx,unsigned char *data){unsigned int n=0;return EVP_DigestFinal_ex((EVP_MD_CTX*)ctx,data,&n)==1&&n==32;}
void ar_sha_free(void *ctx){EVP_MD_CTX_free((EVP_MD_CTX*)ctx);}
