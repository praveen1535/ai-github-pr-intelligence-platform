/** @type {import('next').NextConfig} */
module.exports={output:'standalone',async rewrites(){return[{source:'/api/:path*',destination:(process.env.BACKEND_URL||'http://localhost:8080')+'/api/:path*'}]}};
