(function (global) {
    'use strict';

    const icons = {
        mark: { viewBox: '0 0 32 32', mark: true, paths: [
            ['path', { d: 'M1 4h3V1h22v3h3v19h-3v3H14l-6 5v-5H4v-3H1z' }],
            ['path', { d: 'M6 7h18v5h-6v10h-5V12H6z', fill: 'var(--mark-ink)', stroke: 'none' }]
        ] },
        home: { viewBox: '0 0 24 24', paths: [['rect',{x:3,y:3,width:7,height:8,rx:1.4}],['rect',{x:14,y:3,width:7,height:5,rx:1.4}],['rect',{x:3,y:15,width:7,height:6,rx:1.4}],['rect',{x:14,y:12,width:7,height:9,rx:1.4}]] },
        sliders: { viewBox:'0 0 24 24', paths:[['path',{d:'M3 6h3m5 0h10M3 12h10m5 0h3M3 18h5m5 0h8'}],['circle',{cx:8.5,cy:6,r:2.5}],['circle',{cx:15.5,cy:12,r:2.5}],['circle',{cx:10.5,cy:18,r:2.5}]] },
        shield:{viewBox:'0 0 24 24',paths:[['path',{d:'m12 2 8 3v6q0 7-8 11-8-4-8-11V5zM8.5 12h7'}]]},
        arrows:{viewBox:'0 0 24 24',paths:[['path',{d:'M3 7h17m-4-4 4 4-4 4M21 17H4m4 4-4-4 4-4'}]]},
        console:{viewBox:'0 0 24 24',paths:[['rect',{x:2,y:4,width:20,height:16,rx:3}],['path',{d:'m6 9 3 3-3 3m6 0h5'}]]},
        moon:{viewBox:'0 0 24 24',paths:[['path',{d:'M21 14A9 9 0 0 1 10 3a9.1 9.1 0 1 0 11 11Z'}]]},
        sun:{viewBox:'0 0 24 24',paths:[['circle',{cx:12,cy:12,r:4}],['path',{d:'M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5'}]]},
        language:{viewBox:'0 0 24 24',paths:[['path',{d:'M2 5h13M8 2v3m4 0q-1.5 8-10 12m3-9q1 4 6 7m1 6 5-12 5 12m-8-4h6'}]]},
        refresh:{viewBox:'0 0 24 24',paths:[['path',{d:'M20 10A8.2 8.2 0 1 0 19 17M20 4v6h-6'}]]},
        clock:{viewBox:'0 0 24 24',paths:[['circle',{cx:12,cy:12,r:9}],['path',{d:'M12 6v6l4 2'}]]},
        box:{viewBox:'0 0 24 24',paths:[['path',{d:'m3 7 9-5 9 5v10l-9 5-9-5zM3 7l9 5 9-5m-9 5v10M7 4.8l9 5'}]]},
        cache:{viewBox:'0 0 24 24',paths:[['ellipse',{cx:12,cy:5.5,rx:8.5,ry:3.5}],['path',{d:'M3.5 5.5v13C4 23 20 23 20.5 18.5v-13M3.5 12c.5 4.5 16.5 4.5 17 0'}]]},
        wave:{viewBox:'0 0 24 24',paths:[['path',{d:'M2 12h5l3-8 4 16 3-8h5'}]]},
        chevron:{viewBox:'0 0 24 24',paths:[['path',{d:'m6 9 6 6 6-6'}]]},
        dot:{viewBox:'0 0 24 24',paths:[['path',{d:'m5 12 5 5 9-10'}]]},
        plug:{viewBox:'0 0 24 24',paths:[['path',{d:'m13 7 4-4m0 8 4-4M9 6l9 9m-2-2-5 5H6v-5l5-5m-5 10-3 3'}]]},
        save:{viewBox:'0 0 24 24',paths:[['path',{d:'M4 3h13l4 4v14H3V3zM8 3v6h8V3M7 21v-7h10v7'}]]},
        trash:{viewBox:'0 0 24 24',paths:[['path',{d:'M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15m-9 4v7m4-7v7'}]]},
        add:{viewBox:'0 0 24 24',paths:[['path',{d:'M12 4v16M4 12h16'}]]},
        sidebar:{viewBox:'0 0 24 24',paths:[['rect',{x:3,y:3,width:18,height:18,rx:2}],['path',{d:'M9 3v18'}]]},
        topbar:{viewBox:'0 0 24 24',paths:[['rect',{x:3,y:3,width:18,height:18,rx:2}],['path',{d:'M3 9h18'}]]},
        monitor:{viewBox:'0 0 24 24',paths:[['rect',{x:3,y:3,width:18,height:14,rx:2}],['path',{d:'M8 21h8m-4-4v4'}]]},
        shaft:{viewBox:'0 0 24 24',paths:[['path',{d:'m14 5 5 5M4 20l9-9m-6 2-2-2 7-7 4 4-7 7m5-11 3-3 5 5-3 3'}]]},
        eye:{viewBox:'0 0 24 24',paths:[['path',{d:'M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12Z'}],['circle',{cx:12,cy:12,r:3}]]},
        'eye-off':{viewBox:'0 0 24 24',paths:[['path',{d:'m3 3 18 18M10.6 10.6a2 2 0 0 0 2.8 2.8M9.9 5.3A10.8 10.8 0 0 1 12 5c6.5 0 10 7 10 7a16 16 0 0 1-3.1 3.8M6.2 6.2C3.5 8 2 12 2 12s3.5 7 10 7a10.8 10.8 0 0 0 4-.8'}]]}
    };

    function paintLandscape(canvas, dark) {
        if (!canvas || typeof canvas.getContext !== 'function') return;
        const c = canvas.getContext('2d');
        if (!c) return;
        const r = (x,y,w,h,col) => { c.fillStyle=col; c.fillRect(x,y,w,h); };
        const pick = (a,b) => dark ? b : a;
        let seed=819; const rand=()=>{seed=(seed*16807)%2147483647;return seed/2147483647;};
        c.clearRect(0,0,112,106);
        const sky=c.createLinearGradient(0,0,0,71);
        sky.addColorStop(0,pick('#f8fcfc','#141e27')); sky.addColorStop(.46,pick('#bce8ee','#204552')); sky.addColorStop(.82,pick('#ffe6bc','#617880')); sky.addColorStop(1,pick('#f5cec0','#f4b996')); r(0,0,112,79,sky);
        const gl=c.createRadialGradient(75,42,3,75,42,25); gl.addColorStop(0,pick('#fff9d8','#ffdf9d66')); gl.addColorStop(1,'#fff5c100'); r(47,10,57,62,gl);
        for(let n=0;n<28;n++){const x=Math.floor(rand()*110),y=10+Math.floor(rand()*33);if(dark||n%4===0)r(x,y,1,1,pick('#ffffffcc','#d3f5ffbb'));}
        for(const [x,y] of [[21,24],[92,16],[50,34]]){r(x-1,y,3,1,'#ffffffbc');r(x,y-1,1,3,'#ffffffbc');}
        r(69,35,12,12,pick('#fff8dc','#ffedc3'));
        for(const [x,y,w] of [[1,38,26],[28,41,9],[84,29,18],[74,31,11],[92,30,21],[42,48,22],[56,47,7]]){r(x,y,w,1,pick('#ffffffbc','#a1c0ce55'));r(x+Math.floor(w/3),y-1,Math.floor(w/2),1,pick('#ffffffa1','#85b2c344'));}
        function ridge(points,base,color,snow){for(let i=0;i<points.length-1;i++){const [x0,y0]=points[i],[x1,y1]=points[i+1];for(let x=x0;x<x1;x+=2){const y=Math.round((y0+(y1-y0)*(x-x0)/(x1-x0))/2)*2;r(x,y,2,base-y,color);if(snow&&y<53)r(x,y,2,Math.floor((53-y)*.47+rand()*3),snow);}}}
        ridge([[0,44],[10,51],[18,48],[30,58],[46,40],[52,48],[56,46],[70,58],[76,54],[82,59],[100,43],[112,54]],77,pick('#8bbbc8','#496677'),pick('#deeff0','#9cacba'));
        ridge([[0,49],[12,55],[20,52],[34,63],[52,57],[66,65],[80,62],[90,58],[104,52],[112,55]],78,pick('#5e9dab','#2b5163'));
        const pine=(x,y,h,col)=>{r(x,y-h,1,h,col);for(let l=1;l<=3;l++){const w=Math.max(1,Math.floor(h*(l+2)/22)),tip=y-h+Math.floor(h*(l-1)*.2);for(let k=1;k<=w;k++)r(x-k,tip+Math.floor(k*h*.36/w),2*k+1,Math.ceil(h*.4/w)+1,col);}};
        for(let x=0;x<113;x+=3)pine(x,74,Math.floor(6+rand()*8+Math.abs(x-55)*.18),pick('#427e89','#204456'));
        r(0,73,112,33,pick('#73babb','#376975')); for(let i=0;i<80;i++)r(Math.floor(rand()*112),74+Math.floor(rand()*32),Math.ceil(rand()*9),1,pick('#b0d7d77f','#6da4ac70'));
        for(let i=0;i<18;i++)r(71+Math.floor(rand()*10-6),74+Math.floor(rand()*23),Math.ceil(rand()*9),1,pick('#f9e9b2','#cca278'));
        const p1=pick('#285b65','#143543'),p2=pick('#183f49','#0e2933'),p3=pick('#12353a','#091f2a');
        ridge([[0,59],[12,65],[20,72],[34,73],[46,76],[56,79]],80,p1); for(let x=0;x<45;x+=4)pine(x,75,Math.floor(rand()*17+8),p1); for(let x=83;x<115;x+=4)pine(x,75,Math.floor(rand()*16+8),p1);
        // Cottage, chimney smoke and lit windows on the far bank.
        r(22,66,16,10,'#633f33'); r(30,65,9,11,'#8e5842'); r(25,57,2,7,p2);
        for(let i=0;i<7;i++){
            r(26-i,59+i,8+2*i,1,p2);
            r(32-i,59+i,2*i+1,1,pick('#a56341','#875242'));
        }
        r(23,68,3,4,'#fabe66'); r(25,68,1,4,'#ffdd8d'); r(31,67,3,4,'#ffe98c'); r(35,69,2,7,'#48372e');
        r(26,55,1,1,'#ffffffb0'); r(27,52,2,2,'#ffffff90'); r(29,49,3,2,'#ffffff66');
        ridge([[0,75],[20,76],[30,78],[44,80],[57,83],[64,85]],86,p2); ridge([[68,96],[78,92],[84,85],[92,82],[102,76],[112,74]],99,p2);
        for(const [x,y,h] of [[0,80,42],[12,85,37],[18,88,22],[100,88,30],[107,85,51],[88,90,20]])pine(x,y,h,p2);
        ridge([[0,81],[14,84],[30,93],[42,94],[56,101],[64,101],[78,97],[90,96],[98,87],[112,84]],106,p3);
        for(const [x,y,h] of [[1,97,41],[9,101,29],[26,104,26],[38,105,19],[100,105,39],[108,101,29],[90,101,17]])pine(x,y,h,p3);
        for(const [x,y] of [[15,90],[46,91],[96,78],[63,97],[38,85],[19,82]])r(x,y,1,1,'#ffdc80');
    }

    global.TranslexVisuals = function (app) {
        app.component('ui-icon', {
            props: { name: { type:String, required:true } },
            render() {
                const icon=icons[this.name] || icons.dot;
                return Vue.h('svg', {
                    class:'ui-icon', viewBox:icon.viewBox, width:'1em', height:'1em',
                    'aria-hidden':'true', focusable:'false',
                    fill:icon.mark ? 'currentColor' : 'none',
                    stroke:icon.mark ? 'none' : 'currentColor',
                    'stroke-width':1.75, 'stroke-linecap':'round', 'stroke-linejoin':'round'
                }, icon.paths.map(([tag,attrs]) => Vue.h(tag, attrs)));
            }
        });
        app.component('pixel-landscape', {
            props: { dark: { type:Boolean, default:false } },
            mounted() { this.paint(); },
            watch: { dark() { this.paint(); } },
            methods: { paint() { paintLandscape(this.$el, this.dark); } },
            render() { return Vue.h('canvas',{class:'pixel-landscape',width:112,height:106,'aria-hidden':'true'}); }
        });
    };
})(window);
