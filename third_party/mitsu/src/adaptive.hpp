/**
 * [INPUT]: 两侧文本、语义编码器与选词对。
 * [OUTPUT]: 分方向的稀疏偏好及单行撤销。
 * [POS]: 仅保留哈希、权重和候选，不记录上下文。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
#pragma once
#include "context.hpp"
#include "recent.hpp"
#include <sstream>
#include <locale>
#include <iomanip>
namespace mitsu {
class Adaptive {
    using Features=std::vector<std::pair<U,float>>;
    using Weights=std::map<U,float>;
    using Heads=Recent<Weights,8>;
    using Rows=Recent<Heads,224>;
    Rows rows;
    static constexpr size_t MaxFeatures=40;
    static constexpr U RecentChoice=0x50000000u,Selections=RecentChoice+1;
    /** 保留独立频率项，其他特征按权重绝对值淘汰。 */
    static float& slot(Weights& w,U id){
        if(!w.count(id)&&w.size()>=MaxFeatures){
            auto it=std::min_element(w.begin(),w.end(),[](auto& a,auto& b){
                return a.first<RecentChoice&&(b.first>=RecentChoice||std::abs(a.second)<std::abs(b.second));
            });
            w.erase(it);
        }
        return w[id];
    }
    static U hash(SV s,U domain){
        U n=2166136261u;
        for(Byte b:s)n=(n^b)*16777619u;
        return (n&0x0fffffffu)|(domain<<28);
    }
    static Features features(const ContextModel& net,SV left,SV right){
        Features x={{0,.26f}};
        string l=lower(tail(left,192)),r=lower(right.substr(0,192));
        while(!l.empty()&&l.back()==' ')l.pop_back();
        while(!r.empty()&&r.front()==' ')r.erase(0,1);
        if(!l.empty())x.emplace_back(hash(tail(l,6),1),1.25f);
        if(!r.empty())x.emplace_back(hash(SV(r).substr(0,6),2),1.25f);
        if(!l.empty()||!r.empty()){
            auto a=net.semantic(l+" "+r);
            if(a.used)for(U i=0;i<3;i++){
                auto at=std::max_element(a.logits.begin(),a.logits.end());
                x.emplace_back(1+U(at-a.logits.begin()),.47f/(1+i*.6f));
                *at=-1e20f;
            }
            // 双字窗口覆盖未登录词。英文连续字母视为一词。
            for(bool after:{false,true}){
                SV s=after?r:l;
                size_t p[193]={},n=0;
                while(p[n]<s.size()){
                    size_t j=next(s,p[n]);
                    if(letter(s[p[n]]))while(j<s.size()&&letter(s[j]))++j;
                    p[++n]=j;
                }
                for(size_t i=0;i<n&&i<16;i++){
                    size_t a=after?i:n-i-1,b=a+1;
                    if(!letter(s[p[a]])){
                        if(i+1>=n)break;
                        if(after)++b;else --a;
                    }
                    auto id=hash(s.substr(p[a],p[b]-p[a]),after?4:3);
                    if(std::none_of(x.begin(),x.end(),[&](auto t){return t.first==id;}))
                        x.emplace_back(id,.95f/(1+.06f*i));
                }
            }
        }else x[0].second=1.f;
        return x;
    }
    static float dot(const Weights& w,const Features& x){
        float v=0;
        for(auto [id,value]:x)if(auto it=w.find(id);it!=w.end())v+=it->second*value;
        return v;
    }
public:
    using Delta=Rows::Delta;
    Delta checkpoint(const string& key)const{return rows.checkpoint(key);}
    void undo(Delta&& d){rows.undo(std::move(d));}
    void train(const ContextModel& net,const string& key,string chosen,string other,SV left,SV right){
        if(chosen==other)return;
        auto& words=rows.touch(key);
        if(words.has(chosen))words.touch(chosen);
        if(!other.empty())words.touch(other);
        words.touch(chosen);
        auto x=features(net,left,right);
        // 频率单独衰减，避免长上下文使偏置梯度趋近零。

        float margin=dot(words.touch(chosen),x)-(other.empty()?0.f:dot(words.touch(other),x));
        // d/dmargin log(sigmoid(margin)). A correction against the learned
        // preference has a larger gradient than accepting the expected word.
        float step=.78f/(1.f+std::exp(std::clamp(margin,-12.f,12.f)));
        auto update=[&](Weights& w,float delta){
            for(auto& item:w)if(item.first!=Selections)item.second*=item.first==RecentChoice?.8f:.992f;
            if(delta>0){
                auto& n=slot(w,Selections);
                n=std::min(3.f,n+1);
            }
            auto& recent=slot(w,RecentChoice);
            recent=std::clamp(recent+(delta>0?.5f:-.25f),-3.f,3.f);
            for(auto [id,val]:x){
                auto& v=slot(w,id);
                v=std::clamp(v+val*delta,-3.f,3.f);
            }
        };
        if(!other.empty())update(words.touch(other),-step);
        update(words.touch(chosen),step);
    }
    template<class F>void gains(const ContextModel& net,const string& key,SV l,SV r,F apply)const{
        auto heads=rows.lookup(key);if(!heads)return;
        auto x=features(net,l,r);
        if(l.empty()&&r.empty())x.emplace_back(RecentChoice,1.f);
        heads->each([&](auto& w,auto& h){
            auto count=h.find(Selections);
            apply(w,std::clamp(1.75f*dot(h,x),-3.4f,3.4f),count!=h.end()&&count->second>=2);
        });
    }
    bool erase(SV word){
        bool erased=false;
        rows.removeIf([&](auto& k,auto& heads){
            bool match=heads.has(string(word));
            if(k=="~prediction")heads.each([&](auto& suffix,auto&){match|=word.ends_with(suffix);});
            erased|=match;return match;
        });
        return erased;
    }
    bool empty()const{return rows.empty();}
    void write(std::ostream& out)const{
        out.imbue(std::locale::classic());
        out<<std::setprecision(9);
        rows.ordered([&](auto& key,auto& heads){
            heads.ordered([&](auto& target,auto& w){
                out<<"@rank1\t"<<key<<"\t"<<target<<"\t";
                for(auto [id,a]:w)out<<id<<' '<<a<<' ';
                out<<'\n';
            });
        });
    }
    void load(const string& key,const string& y,const string& data){
        if(rows.full()&&!rows.has(key))throw std::invalid_argument("too many keys");
        auto& heads=rows.touch(key);
        if(heads.full()||heads.has(y)||data.size()>1600)
            throw std::invalid_argument("invalid profile");
        std::istringstream in(data);in.imbue(std::locale::classic());
        auto& w=heads.touch(y);
        U id;float v;
        while(in>>std::ws&&!in.eof()){
            if(in.peek()<'0'||in.peek()>'9'||!(in>>id>>v)||!std::isfinite(v)||std::abs(v)>3||w.size()>=MaxFeatures||!w.emplace(id,v).second)
                throw std::invalid_argument("invalid weight");
        }
        if(w.empty())throw std::invalid_argument("empty profile");
    }
};
}
