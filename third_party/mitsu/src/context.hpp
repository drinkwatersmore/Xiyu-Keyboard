#pragma once
#include "core.hpp"

namespace mitsu {
// Quantized code-switch tagger and semantic encoder. All views into the
// model are immutable and local to this engine. No editor text goes on disk.
class ContextModel {
public:
    static constexpr unsigned H=48,Alphabet=58,MaxThemes=64;
    using Features=std::array<unsigned,8>;
    using Tags=std::array<float,3>;
    using Vector=std::array<float,H>;
    struct Semantic {
        Vector hidden{};
        std::array<float,MaxThemes> logits{};
        unsigned used=0;
    };
    struct TokenTag {
        Byte language=3,confidence=0;
        bool operator==(const TokenTag&) const=default;
    };
private:
    struct Tensor {
        const int8_t* p=nullptr;
        float scale=0;
        void load(SV& in,size_t n){
            scale=read<float>(in,0);
            if(!std::isfinite(scale)||scale<=0 || scale>8 || in.size()<n+4)throw std::runtime_error("invalid context tensor");
            p=reinterpret_cast<const int8_t*>(in.data()+4);in.remove_prefix(n+4);
        }
        float operator[](size_t i)const{return p[i]*scale;}
    };
    Mapping file;
    Tensor letters,window,hiddenBias,classes,tagBias,words,projection,semanticBias,topics,topicBias;
    struct Node {std::vector<std::pair<Byte,U>> edges;U id=0;};
    std::vector<Node> trie{1};
    std::unordered_map<SV,std::vector<unsigned>> senses;
    U nt=0,nw=0;
    void insert(SV s,U id){
        U a=0;
        for(Byte b:s){
            auto& edges=trie[a].edges;
            if(edges.empty() || edges.back().first!=b){
                U idx=trie.size();edges.emplace_back(b,idx);trie.emplace_back();a=idx;
            }else a=edges.back().second;
        }
        trie[a].id=id;
    }
    U step(U i,Byte b)const{
        auto& a=trie[i].edges;
        auto it=std::lower_bound(a.begin(),a.end(),b,[](auto& k,Byte v){return k.first<v;});
        return it!=a.end() && it->first==b?it->second:0;
    }
    static Byte symbol(SV c){
        char x=c.front();
        if(x>='a'&&x<='z')return x-'a'+1;
        if(x>='A'&&x<='Z')return x-'A'+27;
        if(c>="ぁ"&&c<="ヿ")return 53;
        if(c>="一"&&c<="鿿")return 54;
        if(x==' ')return 55;
        if(x>='0'&&x<='9')return 56;
        return 57;
    }
public:
    explicit ContextModel(const string& path):file(path){
        auto s=file.view();if(s.substr(0,4)!="MCX1")throw std::runtime_error("context version");
        s.remove_prefix(4);
        auto number=[&](){U i=read<uint16_t>(s,0);s.remove_prefix(2);return i;};
        auto field=[&](){U n=number();if(!n||n>s.size())throw std::runtime_error("invalid context label");
            auto v=s.substr(0,n);s.remove_prefix(n);return v;};
        nt=number();nw=number();
        if(!nt || nt>MaxThemes || !nw || nw>32768)throw std::runtime_error("context shape");
        for(U i=0;i<nt;++i){
            field();auto n=number();
            for(U j=0;j<n;++j)senses[field()].push_back(i);
        }
        SV prev;
        for(U i=1;i<=nw;++i){
            SV word=field();
            if(prev>=word)throw std::runtime_error("unordered vocabulary");
            insert(word,i);prev=word;
        }
        letters.load(s,Alphabet*Alphabet*8);window.load(s,64*32);hiddenBias.load(s,32);
        classes.load(s,32*3);tagBias.load(s,3);
        words.load(s,(nw+1)*H);projection.load(s,H*H);semanticBias.load(s,H);
        topics.load(s,H*nt);topicBias.load(s,nt);
        if(!s.empty())throw std::runtime_error("trailing context data");
    }
    unsigned numTopics()const{return nt;}
    Tags tagger(const Features& x)const{
        int tmp[32]={};
        for(unsigned i=0;i<8;i++){
            if(x[i]>=Alphabet*Alphabet)throw std::invalid_argument("letter id");
            const auto* emb=letters.p+x[i]*8;
            for(unsigned d=0;d<8;++d){
                auto w=window.p+(i*8+d)*32;
                for(unsigned j=0;j<32;++j)tmp[j]+=emb[d]*w[j];
            }
        }
        Tags scores{tagBias[0],tagBias[1],tagBias[2]};
        float scale=letters.scale*window.scale;
        for(unsigned j=0;j<32;j++){
            float h=std::tanh(tmp[j]*scale+hiddenBias[j]);
            for(unsigned k=0;k<3;k++)scores[k]+=h*classes[j*3+k];
        }
        return scores;
    }
    // Compare only actual word-sized targets. Never fabricate vocabulary.
    float support(const Semantic& v,SV text)const{
        if(!v.used)return 0;
        auto it=senses.find(text);if(it==senses.end())return 0;
        float top=*std::max_element(v.logits.begin(),v.logits.begin()+nt),score=0;
        for(U i:it->second){
            float t=v.logits[i];
            if(t>1.15f && t>=top-4.5f)score=std::max(score,std::clamp(.55f*t-.28f*(top-t),0.f,4.8f));
        }
        return score;
    }
    Semantic encode(const U* ids,unsigned count)const{
        Semantic v;
        int sum[H]={};
        for(unsigned t=0;t<count;++t)if(ids[t]){
            if(ids[t]>nw)throw std::invalid_argument("word id");
            v.used++;
            auto row=words.p+ids[t]*H;
            for(unsigned j=0;j<H;j++)sum[j]+=row[j];
        }
        if(!v.used)return v;
        int tmp[H]={};
        for(unsigned i=0;i<H;++i){
            auto p=projection.p+i*H;
            for(unsigned j=0;j<H;++j)tmp[j]+=sum[i]*p[j];
        }
        float scale=words.scale*projection.scale/std::sqrt(float(v.used));
        for(unsigned i=0;i<H;i++){
            v.hidden[i]=std::tanh(tmp[i]*scale+semanticBias[i]);
            float h=v.hidden[i]*topics.scale;
            for(unsigned j=0;j<nt;j++)v.logits[j]+=h*topics.p[i*nt+j];
        }
        for(unsigned j=0;j<nt;j++)v.logits[j]+=topicBias[j];
        return v;
    }
    // Longest-match segmentation of semantic terms only. The caller supplies
    // either an editor window or a missing phrase suffix, never a profile.
    Semantic semantic(SV text)const{
        auto s=lower(tail(text,2048));
        std::array<U,40> ids{};
        unsigned used=0;
        for(size_t i=0;i<s.size();){
            if(i && letter(s[i]) && letter(s[i-1])){++i;continue;}
            U p=0,found=0;size_t end=i;
            for(size_t j=i;j<s.size();j++){
                p=step(p,Byte(s[j]));if(!p)break;
                if(!trie[p].id)continue;
                if(letter(s[j]) && j+1<s.size() && letter(s[j+1]))continue;
                found=trie[p].id;end=j+1;
            }
            if(!found){i=next(s,i);continue;}
            ids[used++%ids.size()]=found;i=end;
        }
        return encode(ids.data(),std::min<unsigned>(used,ids.size()));
    }
    static float similarity(const Semantic& a,const Vector& b){
        if(!a.used)return 0;
        float ab=0,aa=0,bb=0;
        for(unsigned k=0;k<H;k++){
            ab+=a.hidden[k]*b[k];aa+=a.hidden[k]*a.hidden[k];bb+=b[k]*b[k];
        }
        return ab/std::sqrt(std::max(1e-8f,aa*bb));
    }
    // The tagger sees four neighbours on each side, including case and
    // script. Byte positions are retained to line up with lattice edges.
    std::vector<TokenTag> tags(SV text,SV previous={},const std::vector<TokenTag>* cache=nullptr)const{
        if(text.size()<3 || text.size()>128)return {};
        std::array<Byte,136> x{};
        std::array<unsigned,128> start{};
        unsigned n=0;
        bool boundary=false;
        for(size_t i=0;i<text.size();){
            size_t j=next(text,i);auto b=symbol(text.substr(i,j-i));
            if(b>=27)boundary=true;
            start[n]=i;x[4+n++]=b;i=j;
        }
        if(!boundary && n<10)return {};
        std::vector<TokenTag> result(text.size());
        size_t same=0;
        if(cache && cache->size()==previous.size()){
            while(same<previous.size() && same<text.size() && previous[same]==text[same])++same;
        }
        for(unsigned i=0;i<n;++i){
            if(x[i+4]>52)continue;
            // Both streams must share the entire four-character lookahead.
            if(same && ((i+5<n && start[i+5]<=same) ||
                        (same==text.size() && same==previous.size()))){
                auto t=(*cache)[start[i]];result[start[i]]=t;
                continue;
            }
            Features ids{};
            for(unsigned j=0;j<8;j++)ids[j]=U(x[i+j])*Alphabet+x[i+j+1];
            auto s=tagger(ids);
            auto k=unsigned(std::max_element(s.begin(),s.end())-s.begin());
            auto runner=std::max(s[(k+1)%3],s[(k+2)%3]);
            float margin=s[k]-runner;
            if(margin<.65f)continue;
            result[start[i]]={Byte(k),Byte(margin>2.5f?2:1)};
        }
        return result;
    }
};
}
