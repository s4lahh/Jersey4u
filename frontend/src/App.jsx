import { useState, useEffect } from 'react';
import Navbar from './components/Navbar';
import Hero from './components/Hero';
import DiscoveryBar from './components/DiscoveryBar';
import JerseyCard from './components/JerseyCard';
import CustomizerAtelier from './components/CustomizerAtelier';
import ProductDetailModal from './components/ProductDetailModal';
import CartDrawer from './components/CartDrawer';
import WishlistDrawer from './components/WishlistDrawer';
import CheckoutModal from './components/CheckoutModal';
import AuthModal from './components/AuthModal';
import MyOrdersModal from './components/MyOrdersModal';
import AdminDashboardModal from './components/AdminDashboardModal';
import { apiFetch } from './config/api';
import { STARTER_CATALOG } from './data/starterCatalog';
import './App.css';

const CATALOG_CACHE_KEY = 'jersey4u_catalog_cache';

function readCachedCatalog() {
  try {
    const raw = localStorage.getItem(CATALOG_CACHE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) && parsed.length > 0 ? parsed : [];
  } catch {
    return [];
  }
}

function App() {
  // 1. STATE: Storefront Jerseys Data (instant cache + live sync)
  const [jerseys, setJerseys] = useState(() => readCachedCatalog());
  const [loading, setLoading] = useState(() => readCachedCatalog().length === 0);
  const [isSyncing, setIsSyncing] = useState(true);
  const [error, setError] = useState(null);

  // 2. STATE: Cart Items List (persisted in localStorage)
  const [cartItems, setCartItems] = useState(() => {
    try {
      const saved = localStorage.getItem('jersey4u_cart');
      return saved ? JSON.parse(saved) : [];
    } catch {
      return [];
    }
  });
  const [isCartOpen, setIsCartOpen] = useState(false);

  // 3. STATE: Wishlist Items List (persisted in localStorage)
  const [wishlistItems, setWishlistItems] = useState(() => {
    try {
      const saved = localStorage.getItem('jersey4u_wishlist');
      return saved ? JSON.parse(saved) : [];
    } catch {
      return [];
    }
  });
  const [isWishlistOpen, setIsWishlistOpen] = useState(false);

  // 4. STATE: Selected League / Club Filter
  const [selectedLeague, setSelectedLeague] = useState('all');

  // 5. STATE: Active Product Detail Modal
  const [activeJerseyDetail, setActiveJerseyDetail] = useState(null);

  // 6. STATE: Controlled Search Query & Customizer Selection (Lesson 7)
  const [searchQuery, setSearchQuery] = useState('');
  const [customizerKitId, setCustomizerKitId] = useState(1);

  // 7. STATE: Checkout Modal (Lesson 8)
  const [isCheckoutOpen, setIsCheckoutOpen] = useState(false);

  // 8. STATE: Spring Security 6 & JWT Auth (Phase 9)
  const [authToken, setAuthToken] = useState(() => localStorage.getItem('jersey4u_token') || null);
  const [currentUser, setCurrentUser] = useState(() => {
    try {
      const saved = localStorage.getItem('jersey4u_user');
      return saved ? JSON.parse(saved) : null;
    } catch {
      return null;
    }
  });
  const [isAuthOpen, setIsAuthOpen] = useState(false);
  const [isMyOrdersOpen, setIsMyOrdersOpen] = useState(false);
  const [isAdminOpen, setIsAdminOpen] = useState(false);

  // Sync Cart & Wishlist to localStorage on changes
  useEffect(() => {
    localStorage.setItem('jersey4u_cart', JSON.stringify(cartItems));
  }, [cartItems]);

  useEffect(() => {
    localStorage.setItem('jersey4u_wishlist', JSON.stringify(wishlistItems));
  }, [wishlistItems]);

  // Fetch official kits with instant fallback & background live refresh
  async function fetchJerseysFromVault() {
    let fallbackTimer = null;
    try {
      setIsSyncing(true);
      setError(null);

      // If no cached kits exist and the server is waking up, show starter catalog after 2.5s
      if (jerseys.length === 0) {
        setLoading(true);
        fallbackTimer = setTimeout(() => {
          setJerseys((prev) => (prev.length > 0 ? prev : STARTER_CATALOG));
          setLoading(false);
        }, 2500);
      }

      const data = await apiFetch('/api/jerseys', {}, { timeoutMs: 90000, retries: 2 });
      if (fallbackTimer) clearTimeout(fallbackTimer);

      if (Array.isArray(data) && data.length > 0) {
        setJerseys(data);
        try {
          localStorage.setItem(CATALOG_CACHE_KEY, JSON.stringify(data));
        } catch {
          // Ignore storage quota issues
        }
      }
      setLoading(false);
    } catch (err) {
      if (fallbackTimer) clearTimeout(fallbackTimer);
      console.error('Error fetching jerseys:', err);
      setJerseys((prev) => {
        if (prev.length > 0) return prev;
        return STARTER_CATALOG;
      });
      setLoading(false);
    } finally {
      setIsSyncing(false);
    }
  }

  // Empty dependency array [] -> runs ONLY ONCE when App mounts!
  // Also periodically keeps active cloud session warm while user browses.
  useEffect(() => {
    fetchJerseysFromVault();
    const keepWarmTimer = setInterval(() => {
      apiFetch('/api/health', {}, { timeoutMs: 15000, retries: 0 }).catch(() => {});
    }, 4 * 60 * 1000);
    return () => clearInterval(keepWarmTimer);
  }, []);

  // Client-side filtering by league/club AND live search query
  const normalizedQuery = searchQuery.trim().toLowerCase();
  const filteredJerseys = jerseys.filter((jersey) => {
    const matchesLeague =
      selectedLeague === 'all' ||
      jersey.league?.toLowerCase() === selectedLeague.toLowerCase() ||
      jersey.team?.toLowerCase().includes(selectedLeague.toLowerCase());

    const matchesSearch =
      !normalizedQuery ||
      jersey.name?.toLowerCase().includes(normalizedQuery) ||
      jersey.team?.toLowerCase().includes(normalizedQuery) ||
      jersey.league?.toLowerCase().includes(normalizedQuery);

    return matchesLeague && matchesSearch;
  });

  // Derived totals
  const cartCount = cartItems.reduce((acc, item) => acc + item.quantity, 0);
  const wishlistCount = wishlistItems.length;

  // Handler: Add to Cart (supports blank kits AND custom printed kits via composite lineKey)
  function handleAddToCart(jersey, size = 'M', customization = null) {
    const customName = customization?.customName?.trim() || '';
    const customNumber = customization?.customNumber?.trim() || '';
    const fontFinish = customization?.fontFinish || 'standard';
    const sleevePatch = customization?.sleevePatch || 'none';
    const lineKey = `${jersey.id}-${size}-${customName}-${customNumber}-${fontFinish}-${sleevePatch}`;
    const unitPrice = customization?.totalPrice ?? Number(jersey.price);

    setCartItems((prevItems) => {
      const existingIndex = prevItems.findIndex((item) => item.lineKey === lineKey);

      if (existingIndex > -1) {
        const updated = [...prevItems];
        updated[existingIndex] = {
          ...updated[existingIndex],
          quantity: updated[existingIndex].quantity + 1
        };
        return updated;
      } else {
        return [
          ...prevItems,
          {
            lineKey,
            id: jersey.id,
            name: jersey.name,
            team: jersey.team,
            price: unitPrice,
            imageUrl: jersey.imageUrl,
            inStock: jersey.inStock !== false,
            size: size,
            customName,
            customNumber,
            fontFinish,
            sleevePatch,
            quantity: 1
          }
        ];
      }
    });

    // Auto-open Cart Drawer
    setIsCartOpen(true);
  }

  // Handler: Update Quantity in Cart
  function handleUpdateQuantity(lineKey, delta) {
    setCartItems((prevItems) =>
      prevItems
        .map((item) => {
          const currentKey = item.lineKey || `${item.id}-${item.size}`;
          if (currentKey === lineKey) {
            const nextQty = item.quantity + delta;
            return nextQty > 0 ? { ...item, quantity: nextQty } : null;
          }
          return item;
        })
        .filter(Boolean)
    );
  }

  // Handler: Remove Item from Cart
  function handleRemoveFromCart(lineKey) {
    setCartItems((prevItems) =>
      prevItems.filter((item) => (item.lineKey || `${item.id}-${item.size}`) !== lineKey)
    );
  }

  // Handler: Toggle Wishlist
  function handleToggleWishlist(jersey, isNowLiked) {
    setWishlistItems((prevItems) => {
      if (isNowLiked) {
        if (!prevItems.some((item) => item.id === jersey.id)) {
          return [...prevItems, jersey];
        }
        return prevItems;
      } else {
        return prevItems.filter((item) => item.id !== jersey.id);
      }
    });
  }

  // Handler: Remove from Wishlist
  function handleRemoveWishlist(jersey) {
    setWishlistItems((prevItems) =>
      prevItems.filter((item) => item.id !== jersey.id)
    );
  }

  // Handler: Successful Login / Registration with JWT
  function handleAuthSuccess(data) {
    setAuthToken(data.token);
    const userObj = {
      name: data.name,
      email: data.email,
      phone: data.phone || '',
      role: data.role
    };
    setCurrentUser(userObj);
    localStorage.setItem('jersey4u_token', data.token);
    localStorage.setItem('jersey4u_user', JSON.stringify(userObj));
  }

  // Handler: Logout (clears JWT from memory and localStorage)
  function handleLogout() {
    setAuthToken(null);
    setCurrentUser(null);
    localStorage.removeItem('jersey4u_token');
    localStorage.removeItem('jersey4u_user');
  }

  return (
    <div className="app-layout">
      {/* 1. Header with Connected Navigation & Triggers */}
      <Navbar
        cartCount={cartCount}
        wishlistCount={wishlistCount}
        selectedLeague={selectedLeague}
        onSelectLeague={setSelectedLeague}
        searchQuery={searchQuery}
        onSearchChange={setSearchQuery}
        onOpenCart={() => setIsCartOpen(true)}
        onOpenWishlist={() => setIsWishlistOpen(true)}
        currentUser={currentUser}
        onOpenAuth={() => setIsAuthOpen(true)}
        onOpenMyOrders={() => setIsMyOrdersOpen(true)}
        onOpenAdmin={() => setIsAdminOpen(true)}
        onLogout={handleLogout}
      />

      {/* 2. Hero Section */}
      <Hero
        jerseys={jerseys}
        onQuickAdd={handleAddToCart}
        onOpenDetails={(heroKit) => {
          const match = (heroKit?.id && jerseys.find((j) => j.id === heroKit.id)) || heroKit || jerseys[0];
          setActiveJerseyDetail(match);
        }}
      />

      {/* 3. Sleek Non-Sticky Discovery Bar */}
      <DiscoveryBar
        selectedLeague={selectedLeague}
        onSelectLeague={setSelectedLeague}
        totalCount={filteredJerseys.length}
      />

      {/* 4. Product Catalog Grid */}
      <main className="catalog-wrapper" id="catalog">
        <div className="catalog-container">
          <div className="catalog-header">
            <div>
              <span className="section-kicker">OFFICIAL MATCHDAY COLLECTION</span>
              <h2 className="section-title">
                {selectedLeague === 'all' ? 'All Vault Kits' : `${selectedLeague} Collection`}
              </h2>
            </div>
            <span className="results-badge">
              {loading
                ? 'Loading kits...'
                : isSyncing
                ? `${filteredJerseys.length} Kits • Updating stock`
                : `${filteredJerseys.length} Kits Available`}
            </span>
          </div>

          {loading ? (
            <div className="jersey-grid" aria-label="Loading official matchday kits">
              {[1, 2, 3, 4, 5, 6].map((n) => (
                <div key={n} className="skeleton-jersey-card">
                  <div className="skeleton-media shimmer"></div>
                  <div className="skeleton-body">
                    <div className="skeleton-line short shimmer"></div>
                    <div className="skeleton-line title shimmer"></div>
                    <div className="skeleton-line price shimmer"></div>
                    <div className="skeleton-btn shimmer"></div>
                  </div>
                </div>
              ))}
            </div>
          ) : error ? (
            <div className="catalog-error-card">
              <h3>We couldn&apos;t load the collection</h3>
              <p>Please check your internet connection and try again.</p>
              <button type="button" className="retry-btn" onClick={fetchJerseysFromVault}>
                Try Again
              </button>
            </div>
          ) : filteredJerseys.length === 0 ? (
            <div className="catalog-empty-state">
              <p>
                No kits found
                {selectedLeague !== 'all' ? ` for "${selectedLeague}"` : ''}
                {searchQuery.trim() ? ` matching "${searchQuery.trim()}"` : ''}.
              </p>
              <button
                type="button"
                className="retry-btn"
                onClick={() => {
                  setSelectedLeague('all');
                  setSearchQuery('');
                }}
              >
                Show All Vault Kits
              </button>
            </div>
          ) : (
            <div className="jersey-grid">
              {filteredJerseys.map((jersey) => (
                <JerseyCard
                  key={jersey.id}
                  jersey={jersey}
                  isWishlisted={wishlistItems.some((item) => item.id === jersey.id)}
                  onOpenDetails={(selected) => setActiveJerseyDetail(selected)}
                  onAddToCart={handleAddToCart}
                  onToggleWishlist={handleToggleWishlist}
                />
              ))}
            </div>
          )}
        </div>
      </main>

      {/* 5. Interactive 2D Jersey Customizer Atelier (Lesson 7) */}
      <CustomizerAtelier
        jerseys={jerseys}
        selectedKitId={customizerKitId}
        onSelectKitId={setCustomizerKitId}
        onAddCustomToCart={handleAddToCart}
      />

      {/* 6. Minimal Natural Studio Footer */}
      <footer className="vault-footer">
        <div className="footer-container">
          <div className="footer-brand">
            <span className="footer-logo">⚽ JERSEY4U</span>
            <span className="footer-tagline">THE FOOTBALL VAULT • 100% EMBROIDERED MERCHANDISE</span>
          </div>
          <p className="footer-copy">© 2026 Jersey4U India. Official Matchday Kits &amp; Custom Flocking.</p>
        </div>
      </footer>

      {/* 6. Product Detail Modal */}
      <ProductDetailModal
        jersey={activeJerseyDetail}
        onClose={() => setActiveJerseyDetail(null)}
        onAddToCart={handleAddToCart}
        onToggleWishlist={handleToggleWishlist}
        onCustomize={(kit) => {
          setCustomizerKitId(kit.id);
          const el = document.getElementById('customizer');
          if (el) el.scrollIntoView({ behavior: 'smooth' });
        }}
        isWishlisted={
          activeJerseyDetail
            ? wishlistItems.some((item) => item.id === activeJerseyDetail.id)
            : false
        }
      />

      {/* 7. Slide-Over Cart Drawer */}
      <CartDrawer
        isOpen={isCartOpen}
        onClose={() => setIsCartOpen(false)}
        cartItems={cartItems}
        onUpdateQuantity={handleUpdateQuantity}
        onRemoveItem={handleRemoveFromCart}
        onCheckout={() => {
          setIsCartOpen(false);
          setIsCheckoutOpen(true);
        }}
      />

      {/* 8. Slide-Over Wishlist Drawer */}
      <WishlistDrawer
        isOpen={isWishlistOpen}
        onClose={() => setIsWishlistOpen(false)}
        wishlistItems={wishlistItems}
        onRemoveWishlist={handleRemoveWishlist}
        onMoveToCart={handleAddToCart}
      />

      {/* 9. Full-Stack Checkout Modal (Lesson 8) */}
      <CheckoutModal
        isOpen={isCheckoutOpen}
        onClose={() => setIsCheckoutOpen(false)}
        cartItems={cartItems}
        currentUser={currentUser}
        onOrderSuccess={() => setCartItems([])}
      />

      {/* 10. Spring Security 6 & JWT Auth Modal (Phase 9) */}
      <AuthModal
        isOpen={isAuthOpen}
        onClose={() => setIsAuthOpen(false)}
        onAuthSuccess={handleAuthSuccess}
      />

      {/* 11. Customer Order History Modal (Phase 9) */}
      <MyOrdersModal
        isOpen={isMyOrdersOpen}
        onClose={() => setIsMyOrdersOpen(false)}
        authToken={authToken}
        user={currentUser}
        jerseys={jerseys}
        onOpenJerseyDetails={(kit) => setActiveJerseyDetail(kit)}
      />

      {/* 12. Store Manager Admin Dashboard (Phase 10) */}
      <AdminDashboardModal
        isOpen={isAdminOpen}
        onClose={() => setIsAdminOpen(false)}
        authToken={authToken}
        jerseys={jerseys}
        onRefreshJerseys={fetchJerseysFromVault}
      />
    </div>
  );
}

export default App;
