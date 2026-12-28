#pragma once
#include "core.hpp"
namespace mitsu {
// Four learned pooling queries. The key projections are folded into the embedding table.
// Quantized embedding rows are dequantized only for tokens present in this request.
class Model {
    static constexpr int H=4,W=48,T=16;
    Mapping file;
    std::unordered_map<SV,U> ids;
    const int8_t* table=nullptr;
    float scale=0;
    std::vector<float> bias,A,b,B,c;
public:
    explicit Model(const string& path):file(path){
        SV s=file.view();
        if(s.substr(0,4)!="MRA1")throw std::runtime_error("ranker version");
        U n=read<U>(s,4),k=read<U>(s,8);
        if(n>1000000||!k||k>255)throw std::runtime_error("invalid model shape");
        s.remove_prefix(12);
        for(U j=1;j<=n;j++){
            size_t len=read<Byte>(s,0);
            ids.emplace(s.substr(1,len),j);
            s=s.substr(1+len);
        }
        scale=read<float>(s,0);table=reinterpret_cast<const int8_t*>(s.data()+4);
        s=s.substr(4+(n+1)*(H+W));
        auto load=[&](int size){
            float q=read<float>(s,0);
            std::vector<float> r(size);
            for(int i=0;i<size;i++)r[i]=q*read<int8_t>(s,i+4);
            s=s.substr(size+4);return r;
        };
        bias=load(T*H);A=load(W*W);b=load(W);B=load(W*k);c=load(k);
        if(s.size())throw std::runtime_error("unexpected model data");
    }
    std::vector<float> infer(SV left)const{
        string s=lower(tail(left));std::vector<SV> tokens;
        for(size_t i=0;i<s.size();){
            if(s[i]==' '||s[i]=='\t'||s[i]=='\r'||s[i]=='\n'){++i;continue;}
            size_t j=next(s,i);
            if(letter(s[i])||s[i]=='\'')while(j<s.size()&&(letter(s[j])||s[j]=='\''))++j;
            tokens.emplace_back(s.data()+i,j-i);i=j;
        }
        int t=0,known=0;
        const int8_t* rows[T]={};
        auto push=[&](SV f){
            if(t==T)return;
            auto it=ids.find(f);
            if(it!=ids.end()){rows[t]=table+it->second*(H+W);++known;}
            ++t;
        };
        for(int i=int(tokens.size())-1;i>=0 && t<T;--i){
            if(i)push(string(tokens[i-1])+"~"+string(tokens[i]));
            push(tokens[i]);
        }
        if(!known)return std::vector<float>(c.size(),0);
        float u[W]={};
        for(int h=0;h<H;h++){
            float a[T]={},sum=0;
            for(int i=0;i<t;i++)if(rows[i]){
                a[i]=std::exp(rows[i][h]*scale+bias[i*H+h]);sum+=a[i];
            }
            for(int i=0;i<t;i++)if(rows[i]){
                float g=a[i]*scale/sum;
                for(int d=h*12;d<(h+1)*12;d++)u[d]+=rows[i][H+d]*g;
            }
        }
        auto hidden=b,out=c;
        for(int i=0;i<W;i++)for(int j=0;j<W;j++)hidden[j]+=u[i]*A[i*W+j];
        for(int i=0;i<W;i++){
            float r=std::tanh(hidden[i])+u[i];
            for(size_t j=0;j<out.size();j++)out[j]+=r*B[i*out.size()+j];
        }
        return out;
    }
};
}
